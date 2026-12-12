package com.sixpay.security.application.model;

import java.time.Instant;
import java.util.UUID;

/** Administrative view; unlike the operational query this includes disabled links. */
public record PartnerMachineIdentityAdministrationView(
        UUID id, String machineSubject, String partnerIdentifier,
        boolean enabled, Instant createdAt, Instant updatedAt) { }
