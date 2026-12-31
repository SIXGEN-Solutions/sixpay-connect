package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.input.PartnerM2mRevocationConsultationUseCase.*;
import com.sixpay.administration.application.port.output.M2mRevocationConsultationPort;
import com.sixpay.administration.application.port.output.M2mRevocationObservationPort;
import com.sixpay.security.application.model.PartnerMachineIdentityAdministrationView;
import com.sixpay.security.application.port.input.PartnerMachineIdentityManagementUseCase;
import com.sixpay.security.authentication.AuthenticatedUser;
import com.sixpay.security.authentication.CurrentUserProvider;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.security.access.AccessDeniedException;
import java.util.*;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class PartnerM2mRevocationConsultationServiceTest {
    final M2mRevocationConsultationPort store = mock(M2mRevocationConsultationPort.class);
    final M2mRevocationObservationPort provider = mock(M2mRevocationObservationPort.class);
    final PartnerMachineIdentityManagementUseCase identities = mock(PartnerMachineIdentityManagementUseCase.class);
    final CurrentUserProvider users = mock(CurrentUserProvider.class);
    final PartnerM2mRevocationConsultationService service = new PartnerM2mRevocationConsultationService(store,provider,identities,users);
    final UUID id = UUID.randomUUID();
    final Operation op = new Operation(id,"client","P","C","REMOTE_IN_FLIGHT","UNRESOLVED",2);
    @BeforeEach void setup() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("admin","admin",Set.of("ROLE_ADMIN")));
    }
    @Test void listNeverCallsProviderOrSecurityPersistence() {
        var page = new Page(List.of(op),0,20,1,1);
        when(store.list(null,null,0,20)).thenReturn(page);
        assertEquals(page,service.list(null,null,0,20));
        verifyNoInteractions(provider,identities);
    }
    @Test void invalidPaginationRejected() {
        assertThrows(IllegalArgumentException.class,()->service.list(null,null,0,101));
        assertThrows(IllegalArgumentException.class,()->service.list(null,null,-1,20));
        verifyNoInteractions(store,provider,identities);
    }
    @Test void missingOperationDoesNotReadProvider() {
        when(store.find(id)).thenReturn(Optional.empty());
        assertTrue(service.diagnose(id).isEmpty()); verifyNoInteractions(provider,identities);
    }
    @Test void nonAdminRejected() {
        when(users.requireCurrentUser()).thenReturn(new AuthenticatedUser("user","user",Set.of("ROLE_AUDITOR")));
        assertThrows(AccessDeniedException.class,()->service.list(null,null,0,20));
        assertThrows(AccessDeniedException.class,()->service.diagnose(id));
        verifyNoInteractions(store,provider,identities);
    }
    @Test void observationsNeverAuthorizeMutation() {
        when(store.find(id)).thenReturn(Optional.of(new M2mRevocationConsultationPort.LocalFacts(op,true)));
        when(identities.findAdministrative("client")).thenReturn(Optional.of(
                new PartnerMachineIdentityAdministrationView(id,"client","P",false,null,null)));
        when(identities.isEmergencyRevoked("client")).thenReturn(true);
        for (var value : Observation.values()) {
            when(provider.observe("client")).thenReturn(value);
            var result = service.diagnose(id).orElseThrow();
            assertEquals(value,result.providerObservation()); assertFalse(result.canReconcile());
            assertFalse(result.machineAssociationEnabled()); assertTrue(result.emergencyRevoked());
            assertTrue(result.revocationReserved());
        }
        verify(identities,times(4)).findAdministrative("client");
        verify(identities,times(4)).isEmergencyRevoked("client"); verifyNoMoreInteractions(identities);
    }
}
