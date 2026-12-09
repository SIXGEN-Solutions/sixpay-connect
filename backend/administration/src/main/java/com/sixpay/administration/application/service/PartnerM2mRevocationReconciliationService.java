package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationReconciliationUseCase;
import com.sixpay.administration.application.port.output.M2mRevocationOperationalEvidencePort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.Target;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Objects;

/** Orchestration only: TX1 and TX2 are separate proxied services. No outer transaction or retry. */
public class PartnerM2mRevocationReconciliationService implements PartnerM2mRevocationReconciliationUseCase {
    private final M2mLifecycleCoordinationService lifecycle;
    private final M2mRevocationRecoveryCoordinationService coordination;
    private final KeycloakM2mRevocationConfinementPort provider;
    private final M2mRevocationAtomicFinalizationService finalization;
    private final M2mRevocationOperationalEvidencePort operational;
    private final CurrentUserProvider users;
    private final boolean maintenance;

    public PartnerM2mRevocationReconciliationService(M2mLifecycleCoordinationService lifecycle,
            M2mRevocationRecoveryCoordinationService coordination, KeycloakM2mRevocationConfinementPort provider,
            M2mRevocationAtomicFinalizationService finalization, M2mRevocationOperationalEvidencePort operational,
            CurrentUserProvider users, boolean maintenance) {
        this.lifecycle = Objects.requireNonNull(lifecycle);
        this.coordination = Objects.requireNonNull(coordination);
        this.provider = Objects.requireNonNull(provider);
        this.finalization = Objects.requireNonNull(finalization);
        this.operational = Objects.requireNonNull(operational);
        this.users = Objects.requireNonNull(users);
        this.maintenance = maintenance;
    }

    @Override public Result reconcile(Command command) {
        if (!maintenance) throw new IllegalStateException("Reconciliation maintenance unavailable");
        outsideTransaction();
        String actor = adminActor();
        validate(command);
        // No caller-provided evidence or D12 state. Exact observed version controls initial claim/reclaim.
        try (var lease = operational.acquire(command, actor).orElseThrow(
                () -> new IllegalStateException("Independent operational evidence unavailable"))) {
            var historical = lifecycle.find(command.clientId(), command.correlationId()).orElseThrow(
                    PartnerM2mRevocationReconciliationService::conflict);
            if (historical.kind() != Kind.REVOCATION || !command.clientId().equals(historical.client())
                    || !command.partnerIdentifier().equals(historical.partner())
                    || !command.correlationId().equals(historical.correlation())
                    || historical.version() != command.expectedVersion()
                    || (historical.state() != State.UNRESOLVED && historical.state() != State.RECOVERY_IN_FLIGHT))
                throw conflict();
            var claim = coordination.claim(command.clientId(), command.partnerIdentifier(), command.correlationId(),
                    historical.state(), command.expectedVersion(), (current, interrupted) ->
                        historical.equals(current) && actor.equals(adminActor())
                            && lease.confirmsBeforeClaim(current, interrupted));
            outsideTransaction();
            var expected = new Operation(historical.id(), historical.client(), historical.partner(), historical.correlation(),
                    historical.actor(), Kind.REVOCATION, State.RECOVERY_IN_FLIGHT, historical.version()+1);
            if (!expected.equals(claim) || !actor.equals(adminActor()) || !lease.confirmsClaim(claim)) throw conflict();
            var proof = provider.prove(new Target(claim.client(), claim.partner(), claim.correlation(), claim.id(), claim.version()));
            outsideTransaction();
            if (!actor.equals(adminActor()) || !lease.confirmsClaim(claim)) throw conflict();
            // TX2 validates proof binding, realm, freshness, both journals and Security evidence again.
            var completed = finalization.complete(claim, proof, current -> claim.equals(current)
                    && actor.equals(adminActor()) && lease.confirmsClaim(current));
            // Returning from the separate proxied TX2 call means its commit has completed.
            var expectedCompleted = new Operation(claim.id(), claim.client(), claim.partner(), claim.correlation(),
                    claim.actor(), Kind.REVOCATION, State.COMPLETED, claim.version()+1);
            if (!expectedCompleted.equals(completed)) throw conflict();
            return new Result(completed.client(), completed.partner(), completed.correlation(),
                    ProviderConfinement.valueOf(proof.confinement().name()), false, true, true,
                    "COMPLETED", "COMPLETED", completed.version());
        }
        // On any exception, no compensation, retry, claim release or invented success.
    }

    private String adminActor() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN") || user.passwordChangeRequired())
            throw new AccessDeniedException("ADMIN role required");
        return user.subject();
    }
    private static void outsideTransaction() {
        if (TransactionSynchronizationManager.isActualTransactionActive()
                || TransactionSynchronizationManager.isSynchronizationActive())
            throw new IllegalStateException("Reconciliation requires no enclosing transaction");
    }
    private static void validate(Command c) {
        if (c == null || c.clientId() == null || !c.clientId().matches("[A-Za-z0-9][A-Za-z0-9._-]{0,127}")
                || !valid(c.partnerIdentifier(),64) || !valid(c.correlationId(),150)
                || !"REMOTE_IN_FLIGHT".equals(c.expectedStatus()) || !c.priorWorkersStopped()
                || c.expectedVersion() < 0 || c.expectedVersion() > Long.MAX_VALUE-2)
            throw new IllegalArgumentException("Invalid reconciliation command");
    }
    private static boolean valid(String text,int max) {
        return text != null && !text.isBlank() && text.length() <= max && text.equals(text.strip())
                && text.chars().noneMatch(Character::isISOControl);
    }
    private static IllegalStateException conflict() {
        return new com.sixpay.administration.application.port.input.RevocationReconciliationConflictException("Revocation reconciliation conflict; inspect durable state before retry");
    }
}
