package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase;
import com.sixpay.administration.application.port.output.M2mRevocationConsultationPort;
import com.sixpay.administration.application.port.output.M2mRevocationObservationPort;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.util.Optional;
import java.util.UUID;

public class PartnerM2mRevocationConsultationService implements PartnerM2mRevocationConsultationUseCase {
    private final M2mRevocationConsultationPort operations;
    private final M2mRevocationObservationPort provider;
    private final PartnerMachineIdentityManagementUseCase identities;
    private final CurrentUserProvider users;

    public PartnerM2mRevocationConsultationService(M2mRevocationConsultationPort operations,
            M2mRevocationObservationPort provider, PartnerMachineIdentityManagementUseCase identities,
            CurrentUserProvider users) {
        this.operations = operations; this.provider = provider; this.identities = identities; this.users = users;
    }

    @Override public Page list(String clientId, String partnerIdentifier, int page, int size) {
        admin();
        if (page < 0 || size < 1 || size > 100 || !valid(clientId, 128) || !valid(partnerIdentifier, 64))
            throw new IllegalArgumentException("Invalid reconciliation filters");
        return operations.list(clientId, partnerIdentifier, page, size);
    }

    @Override public Optional<Diagnostic> diagnose(UUID operationId) {
        admin();
        if (operationId == null) throw new IllegalArgumentException("Invalid operation id");
        if (TransactionSynchronizationManager.isActualTransactionActive())
            throw new IllegalStateException("Diagnostic requires no enclosing transaction");
        return operations.find(operationId).map(facts -> {
            var op = facts.operation();
            var identity = identities.findAdministrative(op.clientId()).orElseThrow(
                    () -> new IllegalStateException("Association unavailable"));
            if (!op.partnerIdentifier().equals(identity.partnerIdentifier())
                    || !op.clientId().equals(identity.machineSubject()))
                throw new IllegalStateException("Association inconsistent");
            boolean revoked = identities.isEmergencyRevoked(op.clientId());
            var observation = provider.observe(op.clientId());
            // REC-03B must qualify fencing, ownership and visibility. Never advertise
            // action eligibility merely because a diagnostic looks favourable.
            return new Diagnostic(op, identity.enabled(), revoked, facts.revocationReserved(), observation, false);
        });
    }

    private void admin() {
        var user = users.requireCurrentUser();
        if (!user.hasAuthority("ROLE_ADMIN") || user.passwordChangeRequired())
            throw new AccessDeniedException("Human ADMIN session required");
    }
    private static boolean valid(String value, int max) {
        return value == null || (!value.isBlank() && value.length() <= max && value.equals(value.strip())
                && value.chars().noneMatch(Character::isISOControl));
    }
}
