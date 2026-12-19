package com.sixpay.security.application.exception;

public class PartnerMachineIdentityConflictException extends RuntimeException {
    public PartnerMachineIdentityConflictException() { super("Machine subject already belongs to another partner"); }
}
