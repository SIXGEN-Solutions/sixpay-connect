package com.sixpay.security.application.exception;

public class PartnerMachineIdentityPartnerNotActiveException extends RuntimeException {
    public PartnerMachineIdentityPartnerNotActiveException() { super("Partner is not ACTIVE or does not exist"); }
}
