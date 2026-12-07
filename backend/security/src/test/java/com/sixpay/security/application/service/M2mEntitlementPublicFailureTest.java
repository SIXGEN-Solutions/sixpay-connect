package com.sixpay.security.application.service;

import com.sixpay.security.application.exception.PartnerMachineIdentityNotFoundException;
import com.sixpay.security.application.exception.PartnerMachineIdentityPartnerNotActiveException;
import com.sixpay.security.application.port.input.M2mEntitlementIdentityNotFoundException;
import com.sixpay.security.application.port.input.M2mEntitlementPartnerNotActiveException;
import org.junit.jupiter.api.Test;
import static org.junit.jupiter.api.Assertions.assertInstanceOf;

class M2mEntitlementPublicFailureTest {
    @Test void internalFailuresKeepTheirTypeAndExposePublicContract() {
        assertInstanceOf(M2mEntitlementIdentityNotFoundException.class, new PartnerMachineIdentityNotFoundException());
        assertInstanceOf(M2mEntitlementPartnerNotActiveException.class, new PartnerMachineIdentityPartnerNotActiveException());
    }
}
