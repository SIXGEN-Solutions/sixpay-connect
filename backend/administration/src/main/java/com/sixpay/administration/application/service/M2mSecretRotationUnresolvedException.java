package com.sixpay.administration.application.service;

/** Sanitized, never chains a provider/vault exception that might expose credentials. */
public final class M2mSecretRotationUnresolvedException extends IllegalStateException {
    public M2mSecretRotationUnresolvedException() {
        super("M2M secret rotation requires operator reconciliation");
    }
}
