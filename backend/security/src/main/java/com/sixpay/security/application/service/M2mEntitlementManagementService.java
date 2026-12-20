package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.M2mEntitlementConflictException;
import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.exception.PartnerMachineIdentityPartnerNotActiveException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.M2mEntitlementManagementUseCase;
import com.sixpay.security.application.port.output.M2mEntitlementStore;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.CurrentUserProvider;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import com.sixpay.security.domain.authorization.M2mEntitlementOperation;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy;
import com.sixpay.security.domain.authorization.M2mEntitlementPolicy.ProjectionStatus;
import com.sixpay.security.domain.authorization.M2mEntitlementScope;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;

import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.Set;
import java.util.regex.Pattern;

/** Local transactional foundation only. No external I/O, HTTP exposure or recovery of uncertain operations. */
public class M2mEntitlementManagementService implements M2mEntitlementManagementUseCase {
    private static final Pattern CLIENT = Pattern.compile("[A-Za-z0-9][A-Za-z0-9._-]{0,127}");
    private final CurrentUserProvider users;
    private final PartnerEligibilityPort eligibility;
    private final PartnerMachineIdentityManagementPort identities;
    private final M2mEntitlementStore store;
    private final SecurityAuditPort audit;

    public M2mEntitlementManagementService(CurrentUserProvider users, PartnerEligibilityPort eligibility,
            PartnerMachineIdentityManagementPort identities, M2mEntitlementStore store, SecurityAuditPort audit) {
        this.users = Objects.requireNonNull(users);
        this.eligibility = Objects.requireNonNull(eligibility);
        this.identities = Objects.requireNonNull(identities);
        this.store = Objects.requireNonNull(store);
        this.audit = Objects.requireNonNull(audit);
    }

    // Lock the identity first for a coherent multi-table administrative read; no row creation.
    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PolicyView get(String clientId) {
        adminActor();
        var identity = lockIdentity(clientId);
        return view(identity, store.lockPolicy(identity.id()).orElseGet(M2mEntitlementPolicy::initial));
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public Reservation reserve(String clientId, ReplaceCommand command) {
        String actor = adminActor();
        if (command == null) throw new IllegalArgumentException("Missing entitlement command");
        String partner = required(command.partnerIdentifier(), 64);
        String correlation = required(command.correlationId(), 150);
        String reason = required(command.reason(), 500);
        if (command.expectedVersion() < 0 || command.expectedVersion() == Long.MAX_VALUE)
            throw new IllegalArgumentException("Invalid expected version");
        Set<String> desired = M2mEntitlementScope.validate(command.scopes());
        var identity = lockIdentity(clientId);
        requireOwner(identity, partner);
        requireEligible(identity);
        var storedPolicy = store.lockPolicy(identity.id());
        var before = storedPolicy.orElseGet(M2mEntitlementPolicy::initial);
        String canonical = M2mEntitlementOperation.canonical(partner, command.expectedVersion(), reason, desired);
        var existing = store.findOperation(identity.id(), correlation);
        // Replay BEFORE version check. Confirmed result is reconstructed from immutable request evidence.
        if (existing.isPresent()) {
            var op = existing.get();
            if (!op.canonicalRequest().equals(canonical)) throw new M2mEntitlementConflictException();
            if (op.projectionStatus() == ProjectionStatus.CONFIRMED)
                return new Reservation(view(identity, op.confirmedResult()), true);
            if (before.version() != op.targetVersion() || before.projectionStatus() != op.projectionStatus()
                    || !before.desiredScopes().equals(op.requestedScopes())) throw new M2mEntitlementConflictException();
            return new Reservation(view(identity, before), true);
        }
        if (before.version() != command.expectedVersion() || before.projectionStatus() != ProjectionStatus.CONFIRMED)
            throw new M2mEntitlementConflictException();
        var after = before.reserve(desired);
        Instant now = Instant.now();
        if (storedPolicy.isEmpty()) store.insertInitialPolicy(identity.id(), now);
        store.replacePolicy(identity.id(), before, after, now);
        store.insertOperation(new M2mEntitlementOperation(identity.id(), correlation, before.version(),
                after.version(), partner, actor, reason, canonical, ProjectionStatus.PENDING, now, now));
        record(SecurityAuditEventType.M2M_ENTITLEMENT_REPLACE_RESERVED, identity, actor, correlation, before, after, now);
        if (!before.effectiveScopes().equals(after.effectiveScopes()))
            record(SecurityAuditEventType.M2M_ENTITLEMENT_REMOVED, identity, actor, correlation, before, after, now);
        return new Reservation(view(identity, after), false);
    }

    /** Administration supplies the exact verified projection only after provider read-back. */
    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PolicyView confirm(String clientId, String partnerIdentifier, String correlationId,
                              long targetVersion, List<String> verifiedScopes) {
        String actor = adminActor();
        String partner = required(partnerIdentifier, 64);
        String correlation = required(correlationId, 150);
        var verified = M2mEntitlementScope.validate(verifiedScopes);
        var identity = lockIdentity(clientId);
        requireOwner(identity, partner);
        requireEligible(identity);
        var before = store.lockPolicy(identity.id()).orElseThrow(M2mEntitlementConflictException::new);
        var op = requireOperation(identity, correlation, targetVersion);
        if (!op.requestedScopes().equals(verified)) throw new M2mEntitlementConflictException();
        if (op.projectionStatus() == ProjectionStatus.CONFIRMED) return view(identity, op.confirmedResult());
        requirePending(before, op, targetVersion);
        if (!before.desiredScopes().equals(verified)) throw new M2mEntitlementConflictException();
        var after = before.confirm(verified);
        Instant now = Instant.now();
        store.replacePolicy(identity.id(), before, after, now);
        store.transitionOperation(identity.id(), correlation, targetVersion, ProjectionStatus.CONFIRMED, now);
        if (!before.effectiveScopes().equals(after.effectiveScopes()))
            record(SecurityAuditEventType.M2M_ENTITLEMENT_GRANTED, identity, actor, correlation, before, after, now);
        record(SecurityAuditEventType.M2M_ENTITLEMENT_PROJECTION_RESULT, identity, actor, correlation, before, after, now);
        return view(identity, after);
    }

    @Override @Transactional(propagation = Propagation.REQUIRES_NEW)
    public PolicyView markUnconfirmed(String clientId, String partnerIdentifier, String correlationId,
                                      long targetVersion, ProjectionFailure failure) {
        String actor = adminActor();
        String partner = required(partnerIdentifier, 64);
        String correlation = required(correlationId, 150);
        if (failure == null) throw new IllegalArgumentException("Missing projection failure");
        var identity = lockIdentity(clientId);
        requireOwner(identity, partner);
        // A failure must remain recordable even if a concurrent emergency revocation already won.
        var before = store.lockPolicy(identity.id()).orElseThrow(M2mEntitlementConflictException::new);
        var op = requireOperation(identity, correlation, targetVersion);
        var status = ProjectionStatus.valueOf(failure.name());
        if (op.projectionStatus() == status && before.version() == targetVersion
                && before.projectionStatus() == status) return view(identity, before);
        requirePending(before, op, targetVersion);
        var after = before.uncertain(status);
        Instant now = Instant.now();
        store.replacePolicy(identity.id(), before, after, now);
        store.transitionOperation(identity.id(), correlation, targetVersion, status, now);
        record(SecurityAuditEventType.M2M_ENTITLEMENT_PROJECTION_RESULT, identity, actor, correlation, before, after, now);
        return view(identity, after);
    }

    private M2mEntitlementOperation requireOperation(PartnerMachineIdentityAdministrationView identity,
                                                     String correlation, long version) {
        var op = store.findOperation(identity.id(), correlation).orElseThrow(M2mEntitlementConflictException::new);
        if (op.targetVersion() != version || !op.partnerIdentifier().equals(identity.partnerIdentifier()))
            throw new M2mEntitlementConflictException();
        return op;
    }

    private static void requirePending(M2mEntitlementPolicy policy, M2mEntitlementOperation op, long version) {
        if (policy.version() != version || policy.projectionStatus() != ProjectionStatus.PENDING
                || op.projectionStatus() != ProjectionStatus.PENDING
                || !policy.desiredScopes().equals(op.requestedScopes())) throw new M2mEntitlementConflictException();
    }

    private PartnerMachineIdentityAdministrationView lockIdentity(String clientId) {
        if (clientId == null || !CLIENT.matcher(clientId).matches()) throw new IllegalArgumentException("Invalid client identifier");
        return identities.findForUpdate(clientId).orElseThrow(PartnerMachineIdentityNotFoundException::new);
    }

    private static void requireOwner(PartnerMachineIdentityAdministrationView identity, String partner) {
        if (!partner.equals(identity.partnerIdentifier())) throw new M2mEntitlementConflictException();
    }

    private void requireEligible(PartnerMachineIdentityAdministrationView identity) {
        if (identities.isEmergencyRevoked(identity.machineSubject())) throw new M2mEntitlementConflictException();
        if (!eligibility.isActivePartner(identity.partnerIdentifier())) throw new PartnerMachineIdentityPartnerNotActiveException();
    }

    private String adminActor() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN") || user.passwordChangeRequired()) throw new AccessDeniedException("ADMIN role required");
        return required(user.subject(), 150);
    }

    private static String required(String value, int max) {
        if (value == null || value.isBlank() || value.length() > max || value.chars().anyMatch(Character::isISOControl))
            throw new IllegalArgumentException("Invalid entitlement command text");
        return value;
    }

    private static PolicyView view(PartnerMachineIdentityAdministrationView identity, M2mEntitlementPolicy policy) {
        return new PolicyView(identity.machineSubject(), identity.partnerIdentifier(), policy.desiredScopes(),
                policy.effectiveScopes(), policy.version(), policy.projectionStatus().name());
    }

    private void record(SecurityAuditEventType type, PartnerMachineIdentityAdministrationView identity,
                        String actor, String correlation, M2mEntitlementPolicy before,
                        M2mEntitlementPolicy after, Instant now) {
        // Full reason is retained once in the immutable operation; the audit correlation joins it to this evidence.
        // Bounded detail fits the existing 500-character column even with all five scopes.
        String detail = "version=" + after.version() + ";before=" + M2mEntitlementScope.canonical(before.effectiveScopes())
                + ";after=" + M2mEntitlementScope.canonical(after.effectiveScopes())
                + ";desired=" + M2mEntitlementScope.canonical(after.desiredScopes());
        audit.record(new SecurityAuditEvent(type, actor, null, null, "SIXPAY", detail, now,
                identity.machineSubject(), identity.partnerIdentifier(), correlation, after.projectionStatus().name()));
    }
}
