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
