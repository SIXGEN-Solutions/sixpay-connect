package com.sixpay.security.application.port.input;

/** Public, secret-free conflict raised when an entitlement command conflicts with authoritative state. */
public class M2mEntitlementConflictException extends RuntimeException {
    public M2mEntitlementConflictException() {
        super("M2M entitlement operation conflicts with authoritative state");
    }
}
