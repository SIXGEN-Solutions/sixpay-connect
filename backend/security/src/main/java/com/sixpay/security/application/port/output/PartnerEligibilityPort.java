package com.sixpay.security.application.port.output;

/** Public in-process surface; implemented by a Bootstrap bridge to Partner's public query. */
@FunctionalInterface
public interface PartnerEligibilityPort {
    boolean isActivePartner(String partnerIdentifier);
}
