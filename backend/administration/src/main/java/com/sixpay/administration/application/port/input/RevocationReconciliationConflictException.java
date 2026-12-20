package com.sixpay.administration.application.port.input;

/** Exact state, ownership, version or contradictory-evidence conflict. */
public final class RevocationReconciliationConflictException extends IllegalStateException {
    public RevocationReconciliationConflictException(String message) { super(message); }
}
