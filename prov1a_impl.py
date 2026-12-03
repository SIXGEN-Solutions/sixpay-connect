#!/usr/bin/env python3
"""SIXPAY PROV-1A local, guarded, repeatable patch.

Usage: python prov1a_impl.py --repo PATH [--dry-run | --apply]
No network, git, builds, gates, commits, or branch changes.
"""
from __future__ import annotations
import argparse
import datetime
import difflib
import hashlib
import json
import pathlib
import shutil
import sys

REF = '1fa7c8bc8f3d8770309890fb7add37e86bab93fd'
B = 'backend/security/src/main/java/com/sixpay/security/'
M = B + 'infrastructure/authentication/machine/'
A = B + 'infrastructure/administration/'
C = B + 'configuration/'
D = B + 'domain/administration/'
P = B + 'application/'
T = 'backend/security/src/test/java/com/sixpay/security/'
SQL = 'backend/security/src/main/resources/db/migration/V701__security_m2m_link_audit.sql'

# Git blob identifiers for the explicitly selected SHA. Fail on divergent existing content.
EXPECTED = {
 M+'PartnerMachineIdentityJpaEntity.java':'9bc665266c72616650f87a37be16ae29124dd14e',
 M+'PartnerMachineIdentitySpringDataRepository.java':'c6da451bda30dd19409d2ec119e465d4d45e20d1',
 C+'PartnerMachineIdentityConfiguration.java':'ad6f41ab81ce4d2adbacd2a1a417790172660916',
 D+'SecurityAuditEvent.java':'841a7ce2aac1dc504eda4094e972b750231fae0c',
 D+'SecurityAuditEventType.java':'7a3e3d1ad4c7ff835f3eea47333fbca31e420268',
 A+'JpaSecurityAuditAdapter.java':'3f42db6140f8810f7f89b1dd75f25bd6aac193fb',
 A+'SecurityAuditJpaEntity.java':'e6b38781e6244800a231f5ec91000832b752ba87',
 'backend/bootstrap/src/main/java/com/sixpay/bootstrap/integration/partner/PaymentPartnerIdentityConfiguration.java':'f075fec3d38076bb0aac5a074320f3acd7d2a77b',
}

def replace_once(text, old, new, path):
    n=text.count(old)
    if n != 1:
        raise RuntimeError(f'{path}: expected one anchor, found {n}: {old[:90]!r}')
    return text.replace(old,new,1)

def blob_id(data: bytes):
    return hashlib.sha1(b'blob '+str(len(data)).encode()+b'\x00'+data).hexdigest()

def new_file(s: str) -> str:
    return s.strip('\n')+'\n'

NEW = {}
EDIT = {}

NEW[P+'model/PartnerMachineIdentityAdministrationView.java']=new_file('''
package com.sixpay.security.application.model;

import java.time.Instant;
import java.util.UUID;

/** Administrative view; unlike the operational query this includes disabled links. */
public record PartnerMachineIdentityAdministrationView(
        UUID id, String machineSubject, String partnerIdentifier,
        boolean enabled, Instant createdAt, Instant updatedAt) { }
''')
NEW[P+'port/input/PartnerMachineIdentityManagementUseCase.java']=new_file('''
package com.sixpay.security.application.port.input;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import java.util.Optional;

/** Invoked only by trusted administrative orchestration, never by an M2M principal. */
public interface PartnerMachineIdentityManagementUseCase {
    PartnerMachineIdentityAdministrationView createDisabled(String machineSubject,
            String partnerIdentifier, String correlationId);
    Optional<PartnerMachineIdentityAdministrationView> findAdministrative(String machineSubject);
    PartnerMachineIdentityAdministrationView disable(String machineSubject, String correlationId);
}
''')
NEW[P+'port/output/PartnerMachineIdentityManagementPort.java']=new_file('''
package com.sixpay.security.application.port.output;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import java.util.Optional;

public interface PartnerMachineIdentityManagementPort {
    Optional<PartnerMachineIdentityAdministrationView> find(String machineSubject);
    Optional<PartnerMachineIdentityAdministrationView> findForUpdate(String machineSubject);
    PartnerMachineIdentityAdministrationView insertDisabled(String machineSubject, String partnerIdentifier);
    PartnerMachineIdentityAdministrationView disable(String machineSubject);
}
''')
NEW[P+'port/output/PartnerEligibilityPort.java']=new_file('''
package com.sixpay.security.application.port.output;

/** Public in-process surface; implemented by a Bootstrap bridge to Partner's public query. */
@FunctionalInterface
public interface PartnerEligibilityPort {
    boolean isActivePartner(String partnerIdentifier);
}
''')
NEW[P+'exception/PartnerMachineIdentityConflictException.java']=new_file('''
package com.sixpay.security.application.exception;

public class PartnerMachineIdentityConflictException extends RuntimeException {
    public PartnerMachineIdentityConflictException() { super("Machine subject already belongs to another partner"); }
}
''')
NEW[P+'exception/PartnerMachineIdentityNotFoundException.java']=new_file('''
package com.sixpay.security.application.exception;

public class PartnerMachineIdentityNotFoundException extends RuntimeException {
    public PartnerMachineIdentityNotFoundException() { super("Machine identity link not found"); }
}
''')
NEW[P+'exception/PartnerMachineIdentityPartnerNotActiveException.java']=new_file('''
package com.sixpay.security.application.exception;

public class PartnerMachineIdentityPartnerNotActiveException extends RuntimeException {
    public PartnerMachineIdentityPartnerNotActiveException() { super("Partner is not ACTIVE or does not exist"); }
}
''')
NEW[P+'service/PartnerMachineIdentityMutationService.java']=new_file('''
package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityConflictException;
import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Objects;

/** Writes a Security association and its immutable success audit in the same transaction. */
public class PartnerMachineIdentityMutationService {
    private final PartnerMachineIdentityManagementPort port;
    private final SecurityAuditPort audit;

    public PartnerMachineIdentityMutationService(PartnerMachineIdentityManagementPort port, SecurityAuditPort audit) {
        this.port = Objects.requireNonNull(port);
        this.audit = Objects.requireNonNull(audit);
    }

    @Transactional
    public PartnerMachineIdentityAdministrationView createDisabled(String subject, String partner,
            String actor, String correlationId) {
        var existing = port.find(subject);
        if (existing.isPresent()) {
            if (!existing.get().partnerIdentifier().equals(partner)) {
                throw new PartnerMachineIdentityConflictException();
            }
            return existing.get();
        }
        var created = port.insertDisabled(subject, partner);
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_CREATED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, partner, correlationId, "CREATED"));
        return created;
    }

    @Transactional
    public PartnerMachineIdentityAdministrationView disable(String subject, String actor,
            String correlationId) {
        var existing = port.findForUpdate(subject).orElseThrow(PartnerMachineIdentityNotFoundException::new);
        if (!existing.enabled()) return existing;
        var result = port.disable(subject);
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_DISABLED, actor, null, null,
                "SIXPAY", null, Instant.now(), subject, result.partnerIdentifier(), correlationId, "DISABLED"));
        return result;
    }
}
''')
NEW[P+'service/PartnerMachineIdentityRejectionAuditService.java']=new_file('''
package com.sixpay.security.application.service;

import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.springframework.transaction.annotation.Propagation;
import org.springframework.transaction.annotation.Transactional;
import java.time.Instant;
import java.util.Objects;

/** Must be invoked through a separate Spring bean AFTER mutation transaction exits. */
public class PartnerMachineIdentityRejectionAuditService {
    private final SecurityAuditPort audit;

    public PartnerMachineIdentityRejectionAuditService(SecurityAuditPort audit) {
        this.audit = Objects.requireNonNull(audit);
    }

    @Transactional(propagation = Propagation.REQUIRES_NEW)
    public void rejected(String subject, String partner, String actor, String correlationId, String reasonCode) {
        audit.record(new SecurityAuditEvent(SecurityAuditEventType.M2M_LINK_REJECTED, actor, null,
                null, "SIXPAY", reasonCode, Instant.now(), subject, partner, correlationId, "REJECTED"));
    }
}
''')
NEW[P+'service/PartnerMachineIdentityManagementService.java']=new_file('''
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
''')
NEW[M+'JpaPartnerMachineIdentityManagementAdapter.java']=new_file('''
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
    private static PartnerMachineIdentityAdministrationView view(PartnerMachineIdentityJpaEntity e) {
        return new PartnerMachineIdentityAdministrationView(e.id(), e.machineSubject(), e.partnerIdentifier(),
                e.enabled(), e.createdAt(), e.updatedAt());
    }
}
''')

NEW['backend/bootstrap/src/main/java/com/sixpay/bootstrap/integration/partner/PartnerMachineIdentityManagementWiringConfiguration.java']=new_file('''
package com.sixpay.bootstrap.integration.partner;

import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.application.service.PartnerMachineIdentityManagementService;
import com.sixpay.security.application.service.PartnerMachineIdentityMutationService;
import com.sixpay.security.application.service.PartnerMachineIdentityRejectionAuditService;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

/** Composition only; Security owns management logic and persistence. */
@Configuration(proxyBeanMethods = false)
public class PartnerMachineIdentityManagementWiringConfiguration {
    @Bean
    PartnerMachineIdentityMutationService partnerMachineIdentityMutationService(
            PartnerMachineIdentityManagementPort port, SecurityAuditPort audit) {
        return new PartnerMachineIdentityMutationService(port, audit);
    }
    @Bean
    PartnerMachineIdentityRejectionAuditService partnerMachineIdentityRejectionAuditService(SecurityAuditPort audit) {
        return new PartnerMachineIdentityRejectionAuditService(audit);
    }
    @Bean
    PartnerMachineIdentityManagementUseCase partnerMachineIdentityManagementUseCase(
            CurrentUserProvider users, PartnerEligibilityPort eligibility,
            PartnerMachineIdentityManagementPort port, PartnerMachineIdentityMutationService mutation,
            PartnerMachineIdentityRejectionAuditService rejection) {
        return new PartnerMachineIdentityManagementService(users, eligibility, port, mutation, rejection);
    }
}
''')

NEW[SQL]=new_file('''
-- PROV-1A: additive Security M2M audit. Do not edit V700.
-- The old USER event fields and rows remain compatible.
ALTER TABLE security_audit_events
    ADD COLUMN machine_subject VARCHAR(255),
    ADD COLUMN partner_identifier VARCHAR(64),
    ADD COLUMN correlation_id VARCHAR(150),
    ADD COLUMN outcome VARCHAR(32);

ALTER TABLE security_audit_events DROP CONSTRAINT ck_security_audit_event_type;
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_audit_event_type CHECK (
    event_type IN (
        'LOGIN_SUCCESS', 'LOGIN_FAILURE', 'LOGOUT', 'PASSWORD_CHANGED', 'PASSWORD_RESET',
        'ACCOUNT_LOCKED', 'OIDC_LOGIN_SUCCESS', 'OIDC_LOGIN_FAILURE',
        'IDENTITY_LINKED', 'IDENTITY_UNLINKED', 'AUTH_METHOD_ENABLED', 'AUTH_METHOD_DISABLED',
        'USER_CREATED', 'USER_UPDATED', 'USER_ENABLED', 'USER_DISABLED', 'USER_DELETED',
        'M2M_LINK_CREATED', 'M2M_LINK_DISABLED', 'M2M_LINK_REJECTED'
    )
);

-- Rejections can have an absent partner (e.g. unknown link on disable).
ALTER TABLE security_audit_events ADD CONSTRAINT ck_security_m2m_audit_target CHECK (
    event_type NOT IN ('M2M_LINK_CREATED', 'M2M_LINK_DISABLED', 'M2M_LINK_REJECTED') OR
    (NULLIF(BTRIM(machine_subject), '') IS NOT NULL
        AND NULLIF(BTRIM(correlation_id), '') IS NOT NULL
        AND NULLIF(BTRIM(outcome), '') IS NOT NULL
        AND (event_type = 'M2M_LINK_REJECTED' OR NULLIF(BTRIM(partner_identifier), '') IS NOT NULL))
);
CREATE INDEX ix_security_audit_m2m_subject_time
    ON security_audit_events(machine_subject, occurred_at DESC)
    WHERE machine_subject IS NOT NULL;
CREATE INDEX ix_security_audit_m2m_correlation
    ON security_audit_events(correlation_id)
    WHERE correlation_id IS NOT NULL;

COMMENT ON COLUMN security_audit_events.machine_subject IS 'Canonical non-secret machine subject for M2M administration audit.';
COMMENT ON COLUMN security_audit_events.partner_identifier IS 'Partner identifier targeted by M2M audit.';
COMMENT ON COLUMN security_audit_events.correlation_id IS 'Request correlation for M2M administration audit; never a credential.';
COMMENT ON COLUMN security_audit_events.outcome IS 'M2M operation outcome, distinct from event_type.';
''')

NEW[T+'application/service/PartnerMachineIdentityManagementServiceTest.java']=new_file('''
package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityConflictException;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import java.time.Instant;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerMachineIdentityManagementServiceTest {
    CurrentUserProvider users = mock(CurrentUserProvider.class);
    PartnerEligibilityPort eligibility = mock(PartnerEligibilityPort.class);
    PartnerMachineIdentityManagementPort port = mock(PartnerMachineIdentityManagementPort.class);
    PartnerMachineIdentityMutationService mutations = mock(PartnerMachineIdentityMutationService.class);
    PartnerMachineIdentityRejectionAuditService rejected = mock(PartnerMachineIdentityRejectionAuditService.class);
    PartnerMachineIdentityManagementService service = new PartnerMachineIdentityManagementService(
            users, eligibility, port, mutations, rejected);

    @BeforeEach void admin() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("human-admin", "admin", Set.of("ROLE_ADMIN")));
    }

    @Test void createsOnlyViaDisabledMutation() {
        when(eligibility.isActivePartner("PARTNER_1")).thenReturn(true);
        var view = row("machine-1", "PARTNER_1", false);
        when(mutations.createDisabled("machine-1", "PARTNER_1", "human-admin", "corr-1")).thenReturn(view);
        assertThat(service.createDisabled(" machine-1 ", "PARTNER_1", "corr-1")).isEqualTo(view);
        verify(mutations).createDisabled("machine-1", "PARTNER_1", "human-admin", "corr-1");
    }

    @Test void idempotentExistingLinkDoesNotReactivateOrMutate() {
        var view = row("machine-1", "PARTNER_1", true);
        when(port.find("machine-1")).thenReturn(Optional.of(view));
        assertThat(service.createDisabled("machine-1", "PARTNER_1", "corr-1")).isSameAs(view);
        verifyNoInteractions(mutations, rejected, eligibility);
    }

    @Test void conflictingPartnerIsRejectedAndAudited() {
        when(port.find("machine-1")).thenReturn(Optional.of(row("machine-1", "OTHER", false)));
        assertThatThrownBy(() -> service.createDisabled("machine-1", "PARTNER_1", "corr-1"))
                .isInstanceOf(PartnerMachineIdentityConflictException.class);
        verify(rejected).rejected("machine-1", "PARTNER_1", "human-admin", "corr-1", "MACHINE_PARTNER_CONFLICT");
        verifyNoInteractions(mutations);
    }

    @Test void nonAdminCannotAccessManagementPort() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("other", "other", Set.of()));
        assertThatThrownBy(() -> service.findAdministrative("machine-1")).isInstanceOf(AccessDeniedException.class);
        verifyNoInteractions(port, mutations);
    }

    private static PartnerMachineIdentityAdministrationView row(String s, String p, boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(),s,p,enabled,Instant.EPOCH,Instant.EPOCH);
    }
}
''')
NEW[T+'application/service/PartnerMachineIdentityMutationServiceTest.java']=new_file('''
package com.sixpay.security.application.service;

import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.domain.administration.SecurityAuditEvent;
import com.sixpay.security.domain.administration.SecurityAuditEventType;
import org.junit.jupiter.api.Test;
import org.mockito.ArgumentCaptor;
import java.time.Instant;
import java.util.Optional;
import java.util.UUID;
import static org.assertj.core.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerMachineIdentityMutationServiceTest {
    PartnerMachineIdentityManagementPort port=mock(PartnerMachineIdentityManagementPort.class);
    SecurityAuditPort audit=mock(SecurityAuditPort.class);
    PartnerMachineIdentityMutationService service=new PartnerMachineIdentityMutationService(port,audit);

    @Test void createWritesAudit() {
        var view = row(false);
        when(port.insertDisabled("client-a","PARTNER_A")).thenReturn(view);
        service.createDisabled("client-a", "PARTNER_A", "human", "corr-a");
        var capture=ArgumentCaptor.forClass(SecurityAuditEvent.class);
        verify(audit).record(capture.capture());
        assertThat(capture.getValue().eventType()).isEqualTo(SecurityAuditEventType.M2M_LINK_CREATED);
        assertThat(capture.getValue().machineSubject()).isEqualTo("client-a");
        assertThat(capture.getValue().outcome()).isEqualTo("CREATED");
    }
    @Test void disablingAlreadyDisabledIsNoop() {
        when(port.findForUpdate("client-a")).thenReturn(Optional.of(row(false)));
        service.disable("client-a","human","corr-a");
        verify(port,never()).disable(anyString());
        verifyNoInteractions(audit);
    }
    @Test void disableWritesAuditWhenTransitionOccurs() {
        when(port.findForUpdate("client-a")).thenReturn(Optional.of(row(true)));
        when(port.disable("client-a")).thenReturn(row(false));
        service.disable("client-a","human","corr-a");
        verify(audit).record(argThat(e->e.eventType()==SecurityAuditEventType.M2M_LINK_DISABLED));
    }
    private static PartnerMachineIdentityAdministrationView row(boolean enabled) {
        return new PartnerMachineIdentityAdministrationView(UUID.randomUUID(),"client-a","PARTNER_A",enabled,Instant.EPOCH,Instant.EPOCH);
    }
}
''')

# Patch existing files by stable, exact anchors; none are wholesale replaced.

def patch_entity(s,p):
    s=replace_once(s, '    public boolean enabled() {\n        return enabled;\n    }', '''    public boolean enabled() {
        return enabled;
    }

    public Instant createdAt() { return createdAt; }
    public Instant updatedAt() { return updatedAt; }

    public static PartnerMachineIdentityJpaEntity newDisabled(UUID id, String subject,
            String partner, Instant now) {
        PartnerMachineIdentityJpaEntity result = new PartnerMachineIdentityJpaEntity();
        result.id = id;
        result.machineSubject = subject;
        result.partnerIdentifier = partner;
        result.enabled = false;
        result.createdAt = now;
        result.updatedAt = now;
        return result;
    }

    public void disable(Instant now) {
        if (enabled) { enabled = false; updatedAt = now; }
    }''',p)
    return s
EDIT[M+'PartnerMachineIdentityJpaEntity.java']=patch_entity

def patch_repo(s,p):
    return replace_once(s, 'import org.springframework.data.jpa.repository.JpaRepository;', '''import org.springframework.data.jpa.repository.JpaRepository;
import org.springframework.data.jpa.repository.Lock;
import org.springframework.data.jpa.repository.Query;
import org.springframework.data.repository.query.Param;
import jakarta.persistence.LockModeType;''',p).replace('    Optional<PartnerMachineIdentityJpaEntity> findByMachineSubjectAndEnabledTrue(', '''    Optional<PartnerMachineIdentityJpaEntity> findByMachineSubject(String machineSubject);

    @Lock(LockModeType.PESSIMISTIC_WRITE)
    @Query("select m from PartnerMachineIdentityJpaEntity m where m.machineSubject = :subject")
    Optional<PartnerMachineIdentityJpaEntity> findLockedByMachineSubject(@Param("subject") String subject);

    Optional<PartnerMachineIdentityJpaEntity> findByMachineSubjectAndEnabledTrue(''')
EDIT[M+'PartnerMachineIdentitySpringDataRepository.java']=patch_repo

def patch_enum(s,p):
    return replace_once(s,'    USER_DELETED\n','    USER_DELETED,\n    M2M_LINK_CREATED,\n    M2M_LINK_DISABLED,\n    M2M_LINK_REJECTED\n',p)
EDIT[D+'SecurityAuditEventType.java']=patch_enum

def patch_audit_event(s,p):
    return replace_once(s,'''        String detail,
        Instant occurredAt
) {
}''','''        String detail,
        Instant occurredAt,
        String machineSubject,
        String partnerIdentifier,
        String correlationId,
        String outcome
) {
    /** Preserve all existing USER audit call sites. */
    public SecurityAuditEvent(SecurityAuditEventType eventType, String actorSubject,
            UUID targetUserId, String username, String provider, String detail, Instant occurredAt) {
        this(eventType, actorSubject, targetUserId, username, provider, detail,
                occurredAt, null, null, null, null);
    }
}''',p)
EDIT[D+'SecurityAuditEvent.java']=patch_audit_event

def patch_audit_entity(s,p):
    s=replace_once(s,'    @Column(name = "occurred_at", nullable = false)\n    private Instant occurredAt;', '''    @Column(name = "occurred_at", nullable = false)
    private Instant occurredAt;

    @Column(name = "machine_subject", length = 255)
    private String machineSubject;
    @Column(name = "partner_identifier", length = 64)
    private String partnerIdentifier;
    @Column(name = "correlation_id", length = 150)
    private String correlationId;
    @Column(name = "outcome", length = 32)
    private String outcome;''',p)
    s=replace_once(s,'        this.occurredAt = occurredAt;\n    }', '''        this.occurredAt = occurredAt;
    }

    public SecurityAuditJpaEntity(UUID id, SecurityAuditEventType eventType,
            String actorSubject, UUID targetUserId, String username, String provider,
            String detail, Instant occurredAt, String machineSubject,
            String partnerIdentifier, String correlationId, String outcome) {
        this(id,eventType,actorSubject,targetUserId,username,provider,detail,occurredAt);
        this.machineSubject = machineSubject;
        this.partnerIdentifier = partnerIdentifier;
        this.correlationId = correlationId;
        this.outcome = outcome;
    }''',p)
    return s
EDIT[A+'SecurityAuditJpaEntity.java']=patch_audit_entity

def patch_adapter(s,p):
    return replace_once(s,'''                sanitize(event.detail()),
                event.occurredAt()
''','''                sanitize(event.detail()),
                event.occurredAt(),
                sanitize(event.machineSubject()),
                sanitize(event.partnerIdentifier()),
                sanitize(event.correlationId()),
                sanitize(event.outcome())
''',p)
EDIT[A+'JpaSecurityAuditAdapter.java']=patch_adapter

def patch_config(s,p):
    s=replace_once(s,'import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;',
        'import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;\n'
        'import com.sixpay.security.application.port.output.PartnerMachineIdentityManagementPort;',p)
    s=replace_once(s,'import com.sixpay.security.infrastructure.authentication.machine.JpaPartnerMachineIdentityQueryAdapter;',
        'import com.sixpay.security.infrastructure.authentication.machine.JpaPartnerMachineIdentityQueryAdapter;\n'
        'import com.sixpay.security.infrastructure.authentication.machine.JpaPartnerMachineIdentityManagementAdapter;',p)
    anchor='    @Bean\n    @ConditionalOnMissingBean(PartnerMachineIdentityQueryUseCase.class)'
    insert='''    @Bean
    @ConditionalOnMissingBean(PartnerMachineIdentityManagementPort.class)
    PartnerMachineIdentityManagementPort partnerMachineIdentityManagementPort(
            PartnerMachineIdentitySpringDataRepository repository) {
        return new JpaPartnerMachineIdentityManagementAdapter(repository);
    }

'''
    return replace_once(s,anchor,insert+anchor,p)
EDIT[C+'PartnerMachineIdentityConfiguration.java']=patch_config


def patch_bridge(s,p):
    s=replace_once(s,'import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;', '''import com.sixpay.security.application.port.input.PartnerMachineIdentityQueryUseCase;
import com.sixpay.security.application.port.output.PartnerEligibilityPort;''',p)
    return replace_once(s,'    @Bean\n    PartnerAuthorizationPort paymentPartnerAuthorizationPort(','''    @Bean
    PartnerEligibilityPort machineProvisioningPartnerEligibilityPort(PartnerIdentityQueryUseCase partners) {
        return partnerIdentifier -> partners.findByPartnerIdentifier(partnerIdentifier)
                .map(view -> view.acceptsNewTransactions()).orElse(false);
    }

    @Bean
    PartnerAuthorizationPort paymentPartnerAuthorizationPort(''',p)
EDIT['backend/bootstrap/src/main/java/com/sixpay/bootstrap/integration/partner/PaymentPartnerIdentityConfiguration.java']=patch_bridge

# Embedded unchanged Git blob hashes allow targeted editing without running git/worktree checks.
def plan(root: pathlib.Path):
    if not (root/'README.md').is_file() or not (root/'.gitignore').is_file():
        raise RuntimeError('The supplied path is not a SIXPAY repository root (README.md/.gitignore missing)')
    if not (root/'backend/security/src/main/resources/db/migration/V700__security_baseline.sql').exists():
        raise RuntimeError('Missing V700 Security baseline migration')
    result={}
    manifest_path=root/'.sixpay-local-backups'/'prov1a-applied-manifest.json'
    applied={}
    if manifest_path.is_file():
        manifest=json.loads(manifest_path.read_text(encoding='utf-8'))
        if manifest.get('ref') != REF: raise RuntimeError('Existing patch manifest has a different ref')
        applied=manifest.get('post_blob_ids', {})
    for rel, transform in EDIT.items():
        p=root/rel
        if not p.is_file(): raise RuntimeError(f'Missing selected-revision file: {rel}')
        raw=p.read_bytes(); actual=blob_id(raw)
        # Support safe reruns using the exact byte hashes saved on successful apply.
        if actual == applied.get(rel): continue
        # Windows checkouts can differ solely by CRLF. Only accept that case if
        # the complete LF-normalized bytes match the selected GitHub blob.
        normalized=raw.replace(b'\r\n', b'\n')
        normalized_blob=blob_id(normalized)
        if actual != EXPECTED[rel] and normalized_blob != EXPECTED[rel]:
            raise RuntimeError(
                f'{rel}: unexpected blob {actual}; LF-normalized blob {normalized_blob}; '
                f'expected {EXPECTED[rel]}. Refuse content drift.')
        if actual != EXPECTED[rel]:
            print(f'CRLF-ONLY DIFFERENCE ACCEPTED: {rel}')
        before=raw.decode('utf-8')
        after=transform(normalized.decode('utf-8'),rel)
        if after==normalized.decode('utf-8'): raise RuntimeError(f'{rel}: patch produced no change')
        # Keep the original file's line-ending convention. Never rewrite a CRLF
        # checkout to LF merely because the source blob uses LF.
        if b'\r\n' in raw:
            after=after.replace('\n','\r\n')
        result[rel]=(before,after)
    for rel,body in NEW.items():
        p=root/rel
        if p.exists():
            if p.is_file() and p.read_text(encoding='utf-8')==body: continue
            raise RuntimeError(f'{rel}: exists with different contents; refusing overwrite')
        result[rel]=(None,body)
    return result

def main():
    parser=argparse.ArgumentParser(description=__doc__)
    parser.add_argument('--repo',required=True,type=pathlib.Path,help='SIXPAY local repository root')
    mode=parser.add_mutually_exclusive_group()
    mode.add_argument('--dry-run',action='store_true',help='Default: print planned changes, write nothing')
    mode.add_argument('--apply',action='store_true',help='Write locally after preflight and backup')
    parser.add_argument('--approve-protected-changes',action='store_true',help='Explicit approval for local Security/DDL changes')
    args=parser.parse_args()
    root=args.repo.expanduser().resolve()
    changes=plan(root)
    print(f'PROV-1A reference: {REF}')
    print(f'Mode: {"APPLY" if args.apply else "DRY-RUN"}; planned: {len(changes)} files')
    for rel,(before,after) in sorted(changes.items()):
        print(('ADD ' if before is None else 'MOD ')+rel)
        if not args.apply:
            dif=list(difflib.unified_diff((before or '').splitlines(),after.splitlines(),fromfile=rel+' (old)',tofile=rel+' (new)',lineterm=''))
            for line in dif[:80]:print(line)
            if len(dif)>80: print(f'... {len(dif)-80} additional diff lines')
    if not args.apply:
        print('DRY-RUN COMPLETE: no repository files written, no git checks and no gates.');return 0
    if not args.approve_protected_changes:
        raise RuntimeError('--apply requires --approve-protected-changes for the approved M2M Security/schema changes')
    if not changes: print('Nothing to do (already applied).');return 0
    backup=root/'.sixpay-local-backups'/('prov1a-'+datetime.datetime.now(datetime.timezone.utc).strftime('%Y%m%dT%H%M%SZ'))
    backup.mkdir(parents=True,exist_ok=False)
    written=[]
    try:
        for rel,(before,after) in sorted(changes.items()):
            target=root/rel
            if before is not None:
                dest=backup/rel;dest.parent.mkdir(parents=True,exist_ok=True);shutil.copy2(target,dest)
            target.parent.mkdir(parents=True,exist_ok=True)
            target.write_text(after,encoding='utf-8',newline='')
            written.append((target,before))
    except Exception:
        for target,before in reversed(written):
            if before is None: target.unlink(missing_ok=True)
            else: target.write_text(before,encoding='utf-8',newline='')
        raise
    manifest_path=root/'.sixpay-local-backups'/'prov1a-applied-manifest.json'
    old_manifest={}
    if manifest_path.exists(): old_manifest=json.loads(manifest_path.read_text(encoding='utf-8'))
    hashes=dict(old_manifest.get('post_blob_ids',{}))
    hashes.update({rel:blob_id((root/rel).read_bytes()) for rel in changes})
    manifest_path.write_text(json.dumps({'ref':REF,'post_blob_ids':hashes},indent=2,sort_keys=True)+'\n',encoding='utf-8')
    print(f'APPLIED LOCALLY: {len(written)} files; backups in {backup}')
    print('No tests, git commands, commits, pushes or PRs were performed.')
    return 0

if __name__=='__main__':
    try:sys.exit(main())
    except (RuntimeError, OSError, UnicodeError) as exc:
        print(f'ABORTED: {exc}',file=sys.stderr);sys.exit(2)
