package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityConflictException;
import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.exception.PartnerMachineIdentityPartnerNotActiveException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.dao.DataIntegrityViolationException;
import org.springframework.security.access.AccessDeniedException;
import java.util.Objects;
import java.util.Optional;

/** No ambient transaction: allows mutation rollback before separate rejection audit. */
public class PartnerMachineIdentityManagementService implements PartnerMachineIdentityManagementUseCase {
    private final CurrentUserProvider users;
    private final PartnerEligibilityPort eligibility;
    private final PartnerMachineIdentityManagementPort port;
    private final PartnerMachineIdentityMutationService mutations;
    private final PartnerMachineIdentityRejectionAuditService rejected;

    public PartnerMachineIdentityManagementService(CurrentUserProvider users, PartnerEligibilityPort eligibility,
            PartnerMachineIdentityManagementPort port, PartnerMachineIdentityMutationService mutations,
            PartnerMachineIdentityRejectionAuditService rejected) {
        this.users = Objects.requireNonNull(users);
        this.eligibility = Objects.requireNonNull(eligibility);
        this.port = Objects.requireNonNull(port);
        this.mutations = Objects.requireNonNull(mutations);
        this.rejected = Objects.requireNonNull(rejected);
    }

    @Override
    public PartnerMachineIdentityAdministrationView createDisabled(String rawSubject, String rawPartner,
            String rawCorrelationId) {
        String actor = adminActor();
        String subject = require(rawSubject, "machineSubject", 255);
        String partner = require(rawPartner, "partnerIdentifier", 64);
        String correlation = require(rawCorrelationId, "correlationId", 150);
        try {
            var existing = port.find(subject);
            if (existing.isPresent()) {
                if (!existing.get().partnerIdentifier().equals(partner)) throw new PartnerMachineIdentityConflictException();
                return existing.get();
            }
            if (!eligibility.isActivePartner(partner)) throw new PartnerMachineIdentityPartnerNotActiveException();
            try {
                return mutations.createDisabled(subject, partner, actor, correlation);
            } catch (DataIntegrityViolationException concurrent) {
                // Only a confirmed, exact existing association is an idempotent retry.
                var now = port.find(subject);
                if (now.isPresent()) {
                    if (now.get().partnerIdentifier().equals(partner)) return now.get();
                    throw new PartnerMachineIdentityConflictException();
                }
                throw concurrent;
            }
        } catch (PartnerMachineIdentityConflictException | PartnerMachineIdentityPartnerNotActiveException ex) {
            rejected.rejected(subject, partner, actor, correlation, ex instanceof PartnerMachineIdentityConflictException
                    ? "MACHINE_PARTNER_CONFLICT" : "PARTNER_NOT_ACTIVE");
            throw ex;
        }
    }

    @Override
    public Optional<PartnerMachineIdentityAdministrationView> findAdministrative(String rawSubject) {
        adminActor();
        return port.find(require(rawSubject, "machineSubject", 255));
    }

    @Override
    public PartnerMachineIdentityAdministrationView disable(String rawSubject, String rawCorrelationId) {
        String actor = adminActor();
        String subject = require(rawSubject, "machineSubject", 255);
        String correlation = require(rawCorrelationId, "correlationId", 150);
        try {
            return mutations.disable(subject, actor, correlation);
        } catch (PartnerMachineIdentityNotFoundException ex) {
            // A rejected link must still have a well-formed audit target.
            rejected.rejected(subject, null, actor, correlation, "MACHINE_NOT_FOUND");
            throw ex;
        }
    }

    @Override
    public PartnerMachineIdentityAdministrationView enable(String rawSubject, String rawPartner,
            String rawCorrelationId) {
        String actor = adminActor();
        String subject = require(rawSubject, "machineSubject", 255);
        String partner = require(rawPartner, "partnerIdentifier", 64);
        String correlation = require(rawCorrelationId, "correlationId", 150);
        if (!eligibility.isActivePartner(partner)) throw new PartnerMachineIdentityPartnerNotActiveException();
        var existing = port.find(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!partner.equals(existing.partnerIdentifier())) throw new PartnerMachineIdentityConflictException();
        return mutations.enable(subject, partner, actor, correlation);
    }

    @Override
    public PartnerMachineIdentityAdministrationView emergencyRevoke(String rawSubject, String rawPartner,
            String rawCorrelationId) {
        String actor = adminActor();
        String subject = require(rawSubject, "machineSubject", 255);
        String partner = require(rawPartner, "partnerIdentifier", 64);
        String correlation = require(rawCorrelationId, "correlationId", 150);
        var existing = port.find(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!partner.equals(existing.partnerIdentifier())) throw new PartnerMachineIdentityConflictException();
        return mutations.emergencyRevoke(subject, partner, actor, correlation);
    }

    @Override
    public boolean isEmergencyRevoked(String rawSubject) {
        adminActor();
        return port.isEmergencyRevoked(require(rawSubject, "machineSubject", 255));
    }

    private String adminActor() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN")) throw new AccessDeniedException("ADMIN role required");
        return require(user.subject(), "actor", 150);
    }

    private static String require(String s, String name, int max) {
        if (s == null || s.isBlank()) throw new IllegalArgumentException(name + " must not be blank");
        var v = s.strip();
        if (v.length() > max) throw new IllegalArgumentException(name + " exceeds " + max + " characters");
        if (v.chars().anyMatch(Character::isISOControl)) {
            throw new IllegalArgumentException(name + " contains control characters");
        }
        return v;
    }
}
