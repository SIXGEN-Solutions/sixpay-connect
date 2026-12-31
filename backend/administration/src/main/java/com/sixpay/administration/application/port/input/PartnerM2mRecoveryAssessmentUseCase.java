package com.sixpay.administration.application.port.input;

/** Internal ADMIN assessment only. It never authorizes a state mutation. */
public interface PartnerM2mRecoveryAssessmentUseCase {
    Assessment assess(String clientId, String partnerIdentifier, String correlationId);

    enum ResourceState { ENABLED, DISABLED, MISSING, UNAVAILABLE, NOT_CHECKED }
    enum Disposition {
        PARTNER_INACTIVE,
        KEYCLOAK_UNAVAILABLE,
        KEYCLOAK_MISSING,
        RESOURCE_DIVERGENCE,
        BOTH_ENABLED_AUDIT_UNVERIFIED
    }
    record Assessment(String operationStatus, ResourceState keycloakState,
                      ResourceState securityState, Disposition disposition) {
        /** An assessment is NOT authorization to retry or to declare COMPLETED. */
        public boolean requiresOperatorReview() { return true; }
    }
}
