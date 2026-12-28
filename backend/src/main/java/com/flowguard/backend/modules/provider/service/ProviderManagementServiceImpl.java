package com.flowguard.backend.modules.provider.service;

import com.flowguard.backend.common.enums.ProviderOutcome;
import com.flowguard.backend.common.exception.BadRequestException;
import com.flowguard.backend.common.exception.ResourceNotFoundException;
import com.flowguard.backend.modules.cache.config.FlowGuardCacheConfig;
import com.flowguard.backend.modules.provider.dto.CreatePaymentProviderRequest;
import com.flowguard.backend.modules.provider.dto.PaymentProviderResponse;
import com.flowguard.backend.modules.provider.dto.ProviderHealthResponse;
import com.flowguard.backend.modules.provider.dto.UpdatePaymentProviderRequest;
import com.flowguard.backend.modules.provider.entity.PaymentProvider;
import com.flowguard.backend.modules.provider.repository.PaymentProviderRepository;
import com.flowguard.backend.modules.provider.repository.ProviderResponseRepository;
import com.flowguard.backend.modules.provider.service.ProviderCircuitBreaker.CircuitBreakerSnapshot;
import com.flowguard.backend.modules.provider.spi.PaymentProviderRegistry;
import com.flowguard.backend.modules.provider.spi.ProviderHealthCheckResult;
import java.math.BigDecimal;
import java.math.RoundingMode;
import java.util.List;
import org.springframework.cache.annotation.CacheEvict;
import org.springframework.cache.annotation.Cacheable;
import org.springframework.cache.annotation.Caching;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

@Service
public class ProviderManagementServiceImpl implements ProviderManagementService {

    private final PaymentProviderRepository paymentProviderRepository;
    private final ProviderResponseRepository providerResponseRepository;
    private final PaymentProviderRegistry providerRegistry;
    private final ProviderCircuitBreaker circuitBreaker;

    public ProviderManagementServiceImpl(
            PaymentProviderRepository paymentProviderRepository,
            ProviderResponseRepository providerResponseRepository,
            PaymentProviderRegistry providerRegistry,
            ProviderCircuitBreaker circuitBreaker) {
        this.paymentProviderRepository = paymentProviderRepository;
        this.providerResponseRepository = providerResponseRepository;
        this.providerRegistry = providerRegistry;
        this.circuitBreaker = circuitBreaker;
    }

    @Override
    @Transactional
    @Caching(evict = {
        @CacheEvict(cacheNames = FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE, allEntries = true),
        @CacheEvict(cacheNames = FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE, allEntries = true)
    })
    public PaymentProviderResponse createProvider(CreatePaymentProviderRequest request) {
        String code = request.code().trim();
        if (paymentProviderRepository.findByCode(code).isPresent()) {
            throw new BadRequestException("Payment provider already exists with code: " + code);
        }
        validateRateSum(request.failureRate(), request.timeoutRate());

        PaymentProvider entity = new PaymentProvider(
                code,
                request.name().trim(),
                request.status(),
                request.baseLatencyMs(),
                request.failureRate(),
                request.timeoutRate(),
                request.maxRetryAttempts());
        return PaymentProviderResponse.fromEntity(paymentProviderRepository.save(entity));
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE, key = "'all'")
    public List<PaymentProviderResponse> listProviders() {
        return paymentProviderRepository.findAll().stream()
                .map(PaymentProviderResponse::fromEntity)
                .toList();
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE, key = "#code.trim()")
    public PaymentProviderResponse getProviderByCode(String code) {
        PaymentProvider entity = paymentProviderRepository.findByCode(code.trim())
                .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", code));
        return PaymentProviderResponse.fromEntity(entity);
    }

    @Override
    @Transactional
    @Caching(evict = {
        @CacheEvict(cacheNames = FlowGuardCacheConfig.PROVIDER_CATALOG_CACHE, allEntries = true),
        @CacheEvict(cacheNames = FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE, allEntries = true)
    })
    public PaymentProviderResponse updateProvider(String code, UpdatePaymentProviderRequest request) {
        PaymentProvider entity = paymentProviderRepository.findByCode(code.trim())
                .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", code));

        BigDecimal newFailureRate = request.failureRate() != null ? request.failureRate() : entity.getFailureRate();
        BigDecimal newTimeoutRate = request.timeoutRate() != null ? request.timeoutRate() : entity.getTimeoutRate();
        validateRateSum(newFailureRate, newTimeoutRate);

        if (request.name() != null && !request.name().isBlank()) {
            entity.setName(request.name().trim());
        }
        if (request.status() != null) {
            entity.setStatus(request.status());
        }
        if (request.baseLatencyMs() != null) {
            entity.setBaseLatencyMs(request.baseLatencyMs());
        }
        entity.setFailureRate(newFailureRate);
        entity.setTimeoutRate(newTimeoutRate);
        if (request.maxRetryAttempts() != null) {
            entity.setMaxRetryAttempts(request.maxRetryAttempts());
        }
        if (request.active() != null) {
            entity.setActive(request.active());
        }

        return PaymentProviderResponse.fromEntity(paymentProviderRepository.save(entity));
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE, key = "#code.trim()")
    public ProviderHealthResponse getProviderHealth(String code) {
        PaymentProvider entity = paymentProviderRepository.findByCode(code.trim())
                .orElseThrow(() -> new ResourceNotFoundException("PaymentProvider", code));
        return buildHealthResponse(entity);
    }

    @Override
    @Transactional(readOnly = true)
    @Cacheable(cacheNames = FlowGuardCacheConfig.PROVIDER_HEALTH_CACHE, key = "'all'")
    public List<ProviderHealthResponse> getAllProvidersHealth() {
        return paymentProviderRepository.findAll().stream()
                .map(this::buildHealthResponse)
                .toList();
    }

    private ProviderHealthResponse buildHealthResponse(PaymentProvider entity) {
        com.flowguard.backend.modules.provider.spi.PaymentProvider spi =
                providerRegistry.resolve(entity.getCode());
        ProviderHealthCheckResult probe = spi.checkHealth(
                entity.getCode(), entity.getStatus(), entity.isActive());

        long total = providerResponseRepository.countByPaymentProviderId(entity.getId());
        long success = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                entity.getId(), ProviderOutcome.SUCCESS);
        long failure = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                entity.getId(), ProviderOutcome.FAILURE);
        long timeout = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                entity.getId(), ProviderOutcome.TIMEOUT);
        long pending = providerResponseRepository.countByPaymentProviderIdAndOutcome(
                entity.getId(), ProviderOutcome.PENDING);
        Double avgLatency = providerResponseRepository.findAverageLatencyByProviderId(entity.getId());

        BigDecimal observedSuccessRate = total > 0
                ? BigDecimal.valueOf(success).divide(BigDecimal.valueOf(total), 4, RoundingMode.HALF_UP)
                : null;

        CircuitBreakerSnapshot cb = circuitBreaker.getSnapshot(entity.getCode());

        return new ProviderHealthResponse(
                entity.getCode(),
                entity.getName(),
                probe.providerType(),
                entity.getStatus(),
                probe.operationalStatus(),
                cb.state(),
                cb.consecutiveFailures(),
                entity.isActive(),
                probe.simulated(),
                entity.getBaseLatencyMs(),
                entity.getFailureRate(),
                entity.getTimeoutRate(),
                total,
                success,
                failure,
                timeout,
                pending,
                observedSuccessRate,
                avgLatency,
                probe.checkedAt(),
                probe.details());
    }

    private void validateRateSum(BigDecimal failureRate, BigDecimal timeoutRate) {
        if (failureRate.add(timeoutRate).compareTo(BigDecimal.ONE) > 0) {
            throw new BadRequestException("failureRate + timeoutRate must not exceed 1.0000");
        }
    }
}
