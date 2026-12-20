package com.sixpay.administration.application.service;

/** Non-sensitive state conflict (including a previously reserved command). */
public final class M2mSecretRotationConflictException extends RuntimeException {
    public M2mSecretRotationConflictException() { super("M2M secret rotation operation conflict"); }
}
