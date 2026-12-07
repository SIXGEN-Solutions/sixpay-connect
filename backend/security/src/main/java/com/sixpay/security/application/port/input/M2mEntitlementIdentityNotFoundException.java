package com.sixpay.security.application.port.input;

/** Public Security failure for the reviewed in-process administration surface. */
public class M2mEntitlementIdentityNotFoundException extends RuntimeException {
    public M2mEntitlementIdentityNotFoundException() { super("Machine identity link not found"); }
}
