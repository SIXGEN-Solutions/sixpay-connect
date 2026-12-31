package com.sixpay.security.application.service;

import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase.*;
import com.sixpay.security.application.port.output.PartnerM2mRevocationEvidencePort;
import com.sixpay.security.application.port.output.SecurityAuditPort;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import org.springframework.transaction.support.TransactionSynchronizationManager;
import java.time.Instant;
import java.util.Set;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mRevocationEvidenceServiceTest {
    private final PartnerM2mRevocationEvidencePort evidence = mock(PartnerM2mRevocationEvidencePort.class);
    private final SecurityAuditPort audit = mock(SecurityAuditPort.class);
    private final CurrentUserProvider users = mock(CurrentUserProvider.class);
    private final PartnerM2mRevocationEvidenceService service = new PartnerM2mRevocationEvidenceService(evidence, audit, users);

    private void admin() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("recovery-admin", "admin", Set.of("ROLE_ADMIN")));
    }
    @Test void exactHistoricalEvidenceIsDelegated() {
        admin();
        when(evidence.hasEvidence("client", "partner", "corr", "original")).thenReturn(true);
        assertTrue(service.hasCommittedRevocation("client", "partner", "corr", "original"));
        assertFalse(service.hasCommittedRevocation("client", "partner", "wrong", "original"));
        verifyNoInteractions(audit);
    }
    @Test void nonAdminCannotReadOrWrite() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user", "user", Set.of()));
        assertThrows(AccessDeniedException.class, () -> service.hasCommittedRevocation("client", "partner", "corr", "original"));
        assertThrows(AccessDeniedException.class, () -> service.record("client", "partner", "corr", "original", null));
        verifyNoInteractions(evidence, audit);
    }
    @Test void rejectsInvalidTargetBeforePersistence() {
        admin();
        assertThrows(IllegalArgumentException.class, () -> service.hasCommittedRevocation(" client", "partner", "corr", "original"));
        assertThrows(IllegalArgumentException.class, () -> service.hasCommittedRevocation("client", "partner", "corr", ""));
        verifyNoInteractions(evidence, audit);
    }
    @Test void writeRequiresRealTransactionEvenWithoutProxy() {
        admin();
        assertFalse(TransactionSynchronizationManager.isActualTransactionActive());
        var proof = new Evidence("realm", Instant.now(), UUID.randomUUID(), UUID.randomUUID(), 3, Confinement.ABSENT);
        assertThrows(IllegalStateException.class, () -> service.record("client", "partner", "corr", "original", proof));
        verifyNoInteractions(evidence, audit);
    }
}
