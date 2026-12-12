package com.sixpay.security.application.port.input;

/** Public Security failure for the reviewed in-process administration surface. */
public class M2mEntitlementPartnerNotActiveException extends RuntimeException {
    public M2mEntitlementPartnerNotActiveException() { super("Partner is not ACTIVE or does not exist"); }
}
