package com.flowguard.backend.modules.provider.service;

import com.fasterxml.jackson.core.JsonProcessingException;
import com.fasterxml.jackson.databind.ObjectMapper;
import com.flowguard.backend.common.enums.ProviderOperationType;
import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.entity.ProviderResponse;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.provider.spi.PaymentProviderRegistry;
import com.flowguard.backend.modules.provider.spi.ProviderExecutionResult;
import com.flowguard.backend.modules.provider.spi.ProviderLedgerRecord;
import com.flowguard.backend.modules.provider.spi.ProviderPaymentRequest;
import com.flowguard.backend.modules.provider.spi.ProviderStatusCheckRequest;
import com.flowguard.backend.modules.provider.spi.SimulationScenario;
import com.flowguard.backend.modules.recovery.entity.RetryAttempt;
import com.flowguard.backend.modules.transaction.entity.Transaction;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

/**
 * Coordinates outbound requests to the resolved {@link com.flowguard.backend.modules.provider.spi.PaymentProvider}
 * SPI implementation and persists every outbound request payload and inbound response
 * payload into {@code provider_responses}.
 */
@Service
public class ProviderGatewayServiceImpl implements ProviderGatewayService {

    private static final Logger log = LoggerFactory.getLogger(ProviderGatewayServiceImpl.class);

    private final PaymentProviderRegistry providerRegistry;
    private final ProviderResponseRepository providerResponseRepository;
    private final ProviderCircuitBreaker circuitBreaker;
    private final ObjectMapper objectMapper;

    public ProviderGatewayServiceImpl(
            PaymentProviderRegistry providerRegistry,
            ProviderResponseRepository providerResponseRepository,
            ProviderCircuitBreaker circuitBreaker,
            ObjectMapper objectMapper) {
        this.providerRegistry = providerRegistry;
        this.providerResponseRepository = providerResponseRepository;
        this.circuitBreaker = circuitBreaker;
        this.objectMapper = objectMapper;
    }

    @Override
    @Transactional
    public ProviderResponse dispatchPayment(
            Transaction transaction, SimulationScenario scenario, RetryAttempt retryAttempt) {
        PaymentProvider config = transaction.getPaymentProvider();
        com.flowguard.backend.modules.provider.spi.PaymentProvider spi =
                providerRegistry.resolve(config.getCode());

        SimulationScenario effectiveScenario = scenario != null ? scenario : SimulationScenario.AUTO;

        ProviderPaymentRequest request = new ProviderPaymentRequest(
                transaction.getId(),
                transaction.getReferenceCode(),
                config.getCode(),
                config.getStatus(),
                config.getBaseLatencyMs(),
                config.getFailureRate(),
                config.getTimeoutRate(),
                transaction.getAmount(),
                transaction.getCurrency(),
                transaction.getPayerIdentifier(),
                transaction.getPayeeIdentifier(),
                transaction.getCorrelationId(),
                effectiveScenario);

        Map<String, Object> reqMap = new LinkedHashMap<>();
        reqMap.put("operation", ProviderOperationType.PAYMENT_DISPATCH.name());
        reqMap.put("transactionId", transaction.getId().toString());
        reqMap.put("referenceCode", transaction.getReferenceCode());
        reqMap.put("providerCode", config.getCode());
        reqMap.put("amount", transaction.getAmount());
        reqMap.put("currency", transaction.getCurrency());
        reqMap.put("payerIdentifier", transaction.getPayerIdentifier());
        reqMap.put("payeeIdentifier", transaction.getPayeeIdentifier());
        reqMap.put("correlationId", transaction.getCorrelationId());
        reqMap.put("simulationScenario", effectiveScenario.name());
        if (retryAttempt != null) {
            reqMap.put("retryAttemptNumber", retryAttempt.getAttemptNumber());
        }
        String requestPayload = serializeRequest(reqMap);

        ProviderExecutionResult result = spi.processPayment(request);

        ProviderResponse recorded = new ProviderResponse(
                transaction,
                config,
                retryAttempt,
                ProviderOperationType.PAYMENT_DISPATCH,
                result.outcome(),
                result.providerReference(),
                result.httpStatusCode(),
                result.responseCode(),
                result.responseMessage(),
                result.latencyMs(),
                requestPayload,
                result.rawPayload(),
                result.receivedAt());

        ProviderResponse saved = providerResponseRepository.save(recorded);
        if (saved.getOutcome() == ProviderOutcome.SUCCESS) {
            circuitBreaker.recordSuccess(config.getCode());
        } else if (saved.getOutcome() == ProviderOutcome.FAILURE || saved.getOutcome() == ProviderOutcome.TIMEOUT) {
            circuitBreaker.recordFailure(config.getCode());
        }
        log.info(
                "Recorded provider dispatch txId={} provider={} outcome={} httpStatus={} latencyMs={}",
                transaction.getId(),
                config.getCode(),
                saved.getOutcome(),
                saved.getHttpStatusCode(),
                saved.getLatencyMs());
        return saved;
    }

    @Override
    @Transactional
    public ProviderResponse verifyTransactionStatus(Transaction transaction) {
        PaymentProvider config = transaction.getPaymentProvider();
        com.flowguard.backend.modules.provider.spi.PaymentProvider spi =
                providerRegistry.resolve(config.getCode());

        ProviderStatusCheckRequest request = new ProviderStatusCheckRequest(
                transaction.getId(),
                transaction.getReferenceCode(),
                config.getCode(),
                config.getStatus(),
                config.getBaseLatencyMs(),
                transaction.getProviderTransactionRef(),
                transaction.getCorrelationId());

        Map<String, Object> reqMap = new LinkedHashMap<>();
        reqMap.put("operation", ProviderOperationType.STATUS_VERIFICATION.name());
        reqMap.put("transactionId", transaction.getId().toString());
        reqMap.put("referenceCode", transaction.getReferenceCode());
        reqMap.put("providerCode", config.getCode());
        if (transaction.getProviderTransactionRef() != null) {
            reqMap.put("providerReference", transaction.getProviderTransactionRef());
        }
        reqMap.put("correlationId", transaction.getCorrelationId());
        String requestPayload = serializeRequest(reqMap);

        ProviderExecutionResult result = spi.checkTransactionStatus(request);

        ProviderResponse recorded = new ProviderResponse(
                transaction,
                config,
                null,
                ProviderOperationType.STATUS_VERIFICATION,
                result.outcome(),
                result.providerReference(),
                result.httpStatusCode(),
                result.responseCode(),
                result.responseMessage(),
                result.latencyMs(),
                requestPayload,
                result.rawPayload(),
                result.receivedAt());

        ProviderResponse saved = providerResponseRepository.save(recorded);
        if (saved.getOutcome() == ProviderOutcome.TIMEOUT) {
            circuitBreaker.recordFailure(config.getCode());
        } else if (saved.getOutcome() == ProviderOutcome.SUCCESS) {
            circuitBreaker.recordSuccess(config.getCode());
        }
        log.info(
                "Recorded provider status verification txId={} provider={} outcome={} latencyMs={}",
                transaction.getId(),
                config.getCode(),
                saved.getOutcome(),
                saved.getLatencyMs());
        return saved;
    }

    @Override
    public List<ProviderLedgerRecord> fetchProviderRecords(String providerCode, Instant from, Instant to) {
        com.flowguard.backend.modules.provider.spi.PaymentProvider spi =
                providerRegistry.resolve(providerCode);
        return spi.fetchTransactionRecords(providerCode, from, to);
    }

    @Override
    @Transactional(readOnly = true)
    public List<ProviderResponseDto> getRecordedResponses(UUID transactionId) {
        return providerResponseRepository.findByTransactionIdOrderByReceivedAtAsc(transactionId).stream()
                .map(ProviderResponseDto::fromEntity)
                .toList();
    }

    private String serializeRequest(Map<String, Object> payload) {
        try {
            return objectMapper.writeValueAsString(payload);
        } catch (JsonProcessingException ex) {
            return "{\"serializationError\":true}";
        }
    }
}
