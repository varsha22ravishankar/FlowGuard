package com.flowguard.backend.common.exception;

import com.flowguard.backend.common.enums.TransactionStatus;
import org.springframework.http.HttpStatus;

public class InvalidStateTransitionException extends FlowGuardException {

    private final TransactionStatus fromStatus;
    private final TransactionStatus toStatus;

    public InvalidStateTransitionException(TransactionStatus fromStatus, TransactionStatus toStatus) {
        super(
                HttpStatus.CONFLICT,
                "INVALID_STATE_TRANSITION",
                "Invalid transaction status transition from " + fromStatus + " to " + toStatus);
        this.fromStatus = fromStatus;
        this.toStatus = toStatus;
    }

    public TransactionStatus getFromStatus() {
        return fromStatus;
    }

    public TransactionStatus getToStatus() {
        return toStatus;
    }
}
