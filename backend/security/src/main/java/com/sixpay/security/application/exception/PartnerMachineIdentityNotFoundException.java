package com.sixpay.security.application.exception;

public class PartnerMachineIdentityNotFoundException extends RuntimeException {
    public PartnerMachineIdentityNotFoundException() { super("Machine identity link not found"); }
}
