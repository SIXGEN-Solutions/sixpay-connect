package com.sixpay.administration.application.port.output;

/**
 * Administration-owned output boundary for the Partner active preflight.
 * Bootstrap bridges this interface to the existing Security eligibility port.
 */
@FunctionalInterface
public interface PartnerProvisioningEligibilityPort {
    boolean isActivePartner(String partnerIdentifier);
}
