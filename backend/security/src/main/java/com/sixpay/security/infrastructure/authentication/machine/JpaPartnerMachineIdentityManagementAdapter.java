package com.sixpay.security.infrastructure.authentication.machine;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import java.time.Instant;
import java.util.Objects;
import java.util.Optional;
import java.util.UUID;

public final class JpaPartnerMachineIdentityManagementAdapter implements PartnerMachineIdentityManagementPort {
    private final PartnerMachineIdentitySpringDataRepository repository;
    public JpaPartnerMachineIdentityManagementAdapter(PartnerMachineIdentitySpringDataRepository repository) {
        this.repository = Objects.requireNonNull(repository);
    }
    @Override public Optional<PartnerMachineIdentityAdministrationView> find(String subject) {
        return repository.findByMachineSubject(subject).map(JpaPartnerMachineIdentityManagementAdapter::view);
    }
    @Override public Optional<PartnerMachineIdentityAdministrationView> findForUpdate(String subject) {
        return repository.findLockedByMachineSubject(subject).map(JpaPartnerMachineIdentityManagementAdapter::view);
    }
    @Override public PartnerMachineIdentityAdministrationView insertDisabled(String subject, String partner) {
        Instant now = Instant.now();
        return view(repository.saveAndFlush(PartnerMachineIdentityJpaEntity.newDisabled(UUID.randomUUID(), subject, partner, now)));
    }
    @Override public PartnerMachineIdentityAdministrationView disable(String subject) {
        var entity = repository.findLockedByMachineSubject(subject)
                .orElseThrow(() -> new IllegalStateException("Machine association disappeared during disable"));
        if (entity.enabled()) {
            entity.disable(Instant.now());
            repository.saveAndFlush(entity);
        }
        return view(entity);
    }
    @Override public PartnerMachineIdentityAdministrationView enable(String subject) {
        var entity = repository.findLockedByMachineSubject(subject)
                .orElseThrow(() -> new IllegalStateException("Machine association disappeared during enable"));
        if (!entity.enabled()) {
            entity.enable(Instant.now());
            repository.saveAndFlush(entity);
        }
        return view(entity);
    }
    @Override public PartnerMachineIdentityAdministrationView emergencyRevoke(String subject) {
        var entity = repository.findLockedByMachineSubject(subject)
                .orElseThrow(() -> new IllegalStateException("Machine association missing during emergency revoke"));
        entity.emergencyRevoke(Instant.now());
        return view(repository.saveAndFlush(entity));
    }
    @Override public boolean isEmergencyRevoked(String subject) {
        return repository.findByMachineSubject(subject)
                .map(PartnerMachineIdentityJpaEntity::emergencyRevoked).orElse(false);
    }
    private static PartnerMachineIdentityAdministrationView view(PartnerMachineIdentityJpaEntity e) {
        return new PartnerMachineIdentityAdministrationView(e.id(), e.machineSubject(), e.partnerIdentifier(),
                e.enabled(), e.createdAt(), e.updatedAt());
    }
}
