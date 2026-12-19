package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort;
import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort.Revocation;
import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.security.application.port.input.PartnerM2mRevocationAuditEvidenceQuery;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import java.util.Optional;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mRevocationRecoveryCoordinationServiceTest {
    final M2mRevocationRecoveryCoordinationPort store = mock(M2mRevocationRecoveryCoordinationPort.class);
    final PartnerM2mRevocationAuditEvidenceQuery security = mock(PartnerM2mRevocationAuditEvidenceQuery.class);
    final M2mRevocationRecoveryCoordinationService service = new M2mRevocationRecoveryCoordinationService(store, security);
    final UUID id = UUID.randomUUID();
    Operation op(State state, long version) { return new Operation(id,"client","P","C","original",Kind.REVOCATION,state,version); }
    @BeforeEach void setup() {
        when(store.lockExisting("client")).thenReturn(Optional.of(new Client("P",true)));
        when(store.find("client","C")).thenReturn(Optional.of(op(State.UNRESOLVED,2)));
        when(store.lockRevocation("client")).thenReturn(Optional.of(new Revocation("client","P","C","original","REMOTE_IN_FLIGHT")));
        when(security.hasCommittedRevocation("client","P","C","original")).thenReturn(true);
        when(store.transition(any(),eq(State.RECOVERY_IN_FLIGHT))).thenReturn(true);
    }
    Operation claim() { return service.claim("client","P","C",State.UNRESOLVED,2,(o,interrupted)->!interrupted); }
    @Test void initialClaimPreservesHistoricalIdentity() {
        assertEquals(op(State.RECOVERY_IN_FLIGHT,3),claim());
        verify(store).transition(op(State.UNRESOLVED,2),State.RECOVERY_IN_FLIGHT);
        verify(store,never()).insert(any()); verify(store,never()).lockOrCreate(anyString(),anyString());
    }
    @Test void missingGuardNeverCreatesHistory() {
        when(store.lockExisting("client")).thenReturn(Optional.empty());
        assertThrows(IllegalStateException.class,this::claim);
        verify(store,never()).lockOrCreate(anyString(),anyString()); verify(store,never()).insert(any());
        verify(store,never()).transition(any(),any());
    }
    @Test void barrierAndOwnerRequired() {
        for (var guard : new Client[]{new Client("P",false),new Client("OTHER",true)}) {
            when(store.lockExisting("client")).thenReturn(Optional.of(guard));
            assertThrows(IllegalStateException.class,this::claim);
        }
        verify(store,never()).transition(any(),any());
    }
    @Test void specializedJournalMustMatch() {
        for (var j : new Revocation[]{new Revocation("client","P","C","other","REMOTE_IN_FLIGHT"),
                new Revocation("client","P","other","original","REMOTE_IN_FLIGHT"),
                new Revocation("client","P","C","original","COMPLETED")}) {
            when(store.lockRevocation("client")).thenReturn(Optional.of(j));
            assertThrows(IllegalStateException.class,this::claim);
        }
        verify(store,never()).transition(any(),any());
    }
    @Test void ordinaryAndLegacyBlockersRefuse() {
        when(store.hasUnfinishedOrdinary("client")).thenReturn(true);
        assertThrows(IllegalStateException.class,this::claim);
        when(store.hasUnfinishedOrdinary("client")).thenReturn(false);
        when(store.hasUnfinishedLegacyOrdinary("client")).thenReturn(true);
        assertThrows(IllegalStateException.class,this::claim);
        verify(store,never()).transition(any(),any());
    }
    @Test void securityAndQuiescenceMustBeConfirmed() {
        assertThrows(IllegalStateException.class,()->service.claim("client","P","C",State.UNRESOLVED,2,(o,i)->false));
        when(security.hasCommittedRevocation("client","P","C","original")).thenReturn(false);
        assertThrows(IllegalStateException.class,this::claim);
        verify(store,never()).transition(any(),any());
    }
    @Test void staleVersionAndOverflowAreRejected() {
        assertThrows(IllegalStateException.class,()->service.claim("client","P","C",State.UNRESOLVED,1,(o,i)->true));
        assertThrows(IllegalArgumentException.class,()->service.claim("client","P","C",State.UNRESOLVED,Long.MAX_VALUE-1,(o,i)->true));
        verify(store,never()).transition(any(),any());
    }
    @Test void interruptedRecoveryNeedsExplicitCurrentDiagnosis() {
        when(store.find("client","C")).thenReturn(Optional.of(op(State.RECOVERY_IN_FLIGHT,3)));
        assertThrows(IllegalStateException.class,this::claim);
        assertThrows(IllegalStateException.class,()->service.claim("client","P","C",State.RECOVERY_IN_FLIGHT,3,(o,i)->false));
        assertEquals(op(State.RECOVERY_IN_FLIGHT,4),service.claim("client","P","C",State.RECOVERY_IN_FLIGHT,3,
                (o,i)->i && o.equals(op(State.RECOVERY_IN_FLIGHT,3))));
        verify(store).transition(op(State.RECOVERY_IN_FLIGHT,3),State.RECOVERY_IN_FLIGHT);
    }
    @Test void failedCasDoesNotReturnClaim() {
        when(store.transition(any(),eq(State.RECOVERY_IN_FLIGHT))).thenReturn(false);
        assertThrows(IllegalStateException.class,this::claim);
    }
    @Test void revalidationRejectsSupersededClaim() {
        when(store.find("client","C")).thenReturn(Optional.of(op(State.RECOVERY_IN_FLIGHT,4)));
        assertThrows(IllegalStateException.class,()->service.requireCurrentClaim(op(State.RECOVERY_IN_FLIGHT,3)));
        service.requireCurrentClaim(op(State.RECOVERY_IN_FLIGHT,4));
        verify(store,never()).transition(any(),any());
    }
}
