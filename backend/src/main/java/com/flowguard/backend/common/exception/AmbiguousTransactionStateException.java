package com.flowguard.backend.common.exception;

import com.flowguard.backend.common.enums.TransactionStatus;
import java.util.UUID;
import org.springframework.http.HttpStatus;

/**
 * Thrown when a caller attempts to dispatch or retry a transaction whose current
 * outcome is ambiguous ({@code PENDING} or {@code RECONCILIATION_REQUIRED}).
 *
 * <p>A timeout or pending state is never proof that a payment failed; the system must
 * verify the transaction's authoritative outcome with the provider before retrying.</p>
 */
public class AmbiguousTransactionStateException extends FlowGuardException {

    public AmbiguousTransactionStateException(UUID transactionId, TransactionStatus currentStatus) {
        super(
                HttpStatus.CONFLICT,
                "VERIFICATION_REQUIRED",
                "Transaction " + transactionId + " is in ambiguous status " + currentStatus
                        + ". Verify the authoritative outcome with the provider before retrying.");
    }
}
