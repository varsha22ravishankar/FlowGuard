package com.flowguard.backend.modules.transaction.service;

import com.flowguard.backend.common.response.PagedResponse;
import com.flowguard.backend.modules.provider.dto.ProviderResponseDto;
import com.flowguard.backend.modules.transaction.dto.CreateTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.ProcessTransactionRequest;
import com.flowguard.backend.modules.transaction.dto.TransactionEventResponse;
import com.flowguard.backend.modules.transaction.dto.TransactionFilterCriteria;
import com.flowguard.backend.modules.transaction.dto.TransactionResponse;
import com.flowguard.backend.modules.transaction.dto.TransitionTransactionStatusRequest;
import java.util.List;
import java.util.UUID;
import org.springframework.data.domain.Pageable;

/**
 * Core transaction management and lifecycle orchestration contract.
 */
public interface TransactionService {

    TransactionResponse createTransaction(CreateTransactionRequest request, String idempotencyKey);

    TransactionResponse getTransactionById(UUID id);

    TransactionResponse getTransactionByReferenceCode(String referenceCode);

    PagedResponse<TransactionResponse> listTransactions(TransactionFilterCriteria criteria, Pageable pageable);

    TransactionResponse transitionStatus(UUID id, TransitionTransactionStatusRequest request);

    TransactionResponse processTransaction(UUID id, ProcessTransactionRequest request);

    TransactionResponse verifyTransactionStatus(UUID id);

    List<TransactionEventResponse> getTransactionEvents(UUID id);

    List<ProviderResponseDto> getProviderResponses(UUID id);
}
