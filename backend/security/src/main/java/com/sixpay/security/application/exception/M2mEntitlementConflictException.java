package com.sixpay.security.application.exception;

/** Safe conflict description: never echo request content or provider payload. */
public class M2mEntitlementConflictException extends RuntimeException {
    public M2mEntitlementConflictException() { super("M2M entitlement operation conflicts with authoritative state"); }
}
