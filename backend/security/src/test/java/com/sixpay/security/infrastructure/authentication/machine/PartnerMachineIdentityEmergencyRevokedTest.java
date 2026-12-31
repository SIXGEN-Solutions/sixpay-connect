package com.sixpay.security.infrastructure.authentication.machine;

import org.junit.jupiter.api.Test;
import java.time.Instant;
import java.util.UUID;
import static org.junit.jupiter.api.Assertions.*;

class PartnerMachineIdentityEmergencyRevokedTest {
    @Test void revokedMachineCannotBeEnabledEvenAfterItWasDisabled() {
        var entity = PartnerMachineIdentityJpaEntity.newDisabled(
                UUID.randomUUID(), "machine-1", "PARTNER-1", Instant.EPOCH);
        entity.enable(Instant.EPOCH.plusSeconds(1));
        entity.emergencyRevoke(Instant.EPOCH.plusSeconds(2));
        assertTrue(entity.emergencyRevoked());
        assertFalse(entity.enabled());
        assertThrows(IllegalStateException.class, () -> entity.enable(Instant.EPOCH.plusSeconds(3)));
    }
}
