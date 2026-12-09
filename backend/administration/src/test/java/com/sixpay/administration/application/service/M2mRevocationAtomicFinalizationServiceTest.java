package com.sixpay.administration.application.service;

import com.sixpay.administration.application.port.output.M2mLifecycleCoordinationPort.*;
import com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort.*;
import com.sixpay.administration.application.port.output.M2mRevocationRecoveryCoordinationPort;
import com.sixpay.security.application.port.input.PartnerM2mRevocationReconciliationAuditUseCase;
import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class M2mRevocationAtomicFinalizationServiceTest {
    private final Instant now = Instant.parse("2026-12-08T12:00:00Z");
    private final Operation claim = new Operation(UUID.randomUUID(), "client", "P", "C", "original",
            Kind.REVOCATION, State.RECOVERY_IN_FLIGHT, 3);
    private final Target target = new Target(claim.client(), claim.partner(), claim.correlation(), claim.id(), claim.version());
    private Proof proof(Target t, String realm, Instant time, Confinement kind, UUID id) {
        return new Proof(t, realm, time, UUID.randomUUID(), kind, id);
    }
    private void validate(Proof p) { M2mRevocationAtomicFinalizationService.validateProof(claim, p, "local", now); }
    @Test void acceptsBothConfinementShapes() {
        assertDoesNotThrow(() -> validate(proof(target,"local",now,Confinement.ABSENT,null)));
        assertDoesNotThrow(() -> validate(proof(target,"local",now,Confinement.DISABLED,UUID.randomUUID())));
    }
    @Test void rejectsWrongTargetOrClaimVersion() {
        for (Target wrong : new Target[]{new Target("other","P","C",claim.id(),3),
                new Target("client","OTHER","C",claim.id(),3), new Target("client","P","OTHER",claim.id(),3),
                new Target("client","P","C",UUID.randomUUID(),3), new Target("client","P","C",claim.id(),2)}) {
            assertThrows(IllegalStateException.class, () -> validate(proof(wrong,"local",now,Confinement.ABSENT,null)));
        }
    }
    @Test void rejectsWrongRealmAndMissingReference() {
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"other",now,Confinement.ABSENT,null)));
        assertThrows(IllegalStateException.class, () -> validate(new Proof(target,"local",now,null,Confinement.ABSENT,null)));
    }
    @Test void rejectsStaleAndFutureProof() {
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"local",now.minusSeconds(61),Confinement.ABSENT,null)));
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"local",now.plusNanos(1),Confinement.ABSENT,null)));
        assertDoesNotThrow(() -> validate(proof(target,"local",now.minusSeconds(60),Confinement.ABSENT,null)));
    }
    @Test void rejectsContradictoryProviderIdentity() {
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"local",now,Confinement.ABSENT,UUID.randomUUID())));
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"local",now,Confinement.DISABLED,null)));
        assertThrows(IllegalStateException.class, () -> validate(proof(target,"local",now,null,null)));
    }
    @Test void rejectsInvalidClaimStateKindAndVersion() {
        for (Operation bad : new Operation[]{new Operation(claim.id(),"client","P","C","original",Kind.ACTIVATION,State.RECOVERY_IN_FLIGHT,3),
                new Operation(claim.id(),"client","P","C","original",Kind.REVOCATION,State.COMPLETED,3),
                new Operation(claim.id(),"client","P","C","original",Kind.REVOCATION,State.RECOVERY_IN_FLIGHT,0),
                new Operation(claim.id(),"client","P","C","original",Kind.REVOCATION,State.RECOVERY_IN_FLIGHT,Long.MAX_VALUE)}) {
            assertThrows(IllegalStateException.class, () -> M2mRevocationAtomicFinalizationService.validateProof(bad,
                    proof(target,"local",now,Confinement.ABSENT,null),"local",now));
        }
    }
    @Test void directInvocationWithoutTransactionFailsBeforeStoreOrAudit() {
        var store = mock(M2mRevocationRecoveryCoordinationPort.class);
        var coordination = mock(M2mRevocationRecoveryCoordinationService.class);
        var audit = mock(PartnerM2mRevocationReconciliationAuditUseCase.class);
        var service = new M2mRevocationAtomicFinalizationService(store,coordination,audit,"local");
        assertThrows(IllegalStateException.class, () -> service.complete(claim,proof(target,"local",now,Confinement.ABSENT,null),c -> true));
        verifyNoInteractions(store,coordination,audit);
    }
}
