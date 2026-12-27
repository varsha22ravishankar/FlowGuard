package com.flowguard.backend.modules.idempotency.service;

import com.flowguard.backend.modules.idempotency.dto.IdempotencyRecordResponse;
import java.util.UUID;
import java.util.function.Function;
import java.util.function.Supplier;

/**
 * Coordinates idempotent execution of mutating financial endpoints so repeated or
 * concurrent duplicate requests never create duplicate transactions or trigger duplicate
 * payment provider calls.
 */
public interface IdempotencyService {

    String IDEMPOTENCY_KEY_HEADER = "Idempotency-Key";
    String IDEMPOTENCY_REPLAYED_HEADER = "Idempotency-Replayed";

    <T> IdempotencyExecutionResult<T> execute(
            String rawIdempotencyKey,
            String endpoint,
            Object requestPayload,
            int successHttpStatus,
            Class<T> responseType,
            Function<T, UUID> transactionIdExtractor,
            Supplier<T> action);

    IdempotencyRecordResponse getByKey(String idempotencyKey);
}
