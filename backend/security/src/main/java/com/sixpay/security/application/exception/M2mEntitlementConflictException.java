package com.sixpay.security.application.exception;

/** Safe conflict description: never echo request content or provider payload. */
public class M2mEntitlementConflictException extends
        com.sixpay.security.application.port.input.M2mEntitlementConflictException {
    public M2mEntitlementConflictException() { super(); }
}
