package com.sixpay.administration.application.service;

public final class M2mEmergencyRevocationConflictException extends RuntimeException {
    public M2mEmergencyRevocationConflictException() { super("Conflicting M2M lifecycle operation"); }
}
