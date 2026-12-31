package com.sixpay.administration.api;

import org.junit.jupiter.api.Test;
import org.springframework.security.access.prepost.PreAuthorize;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;

class GeneralParameterSecurityAnnotationTest {
    @Test
    void controllerRequiresAdminRole() {
        PreAuthorize annotation = GeneralParameterManagementController.class.getAnnotation(PreAuthorize.class);
        assertNotNull(annotation);
        assertEquals("hasRole('ADMIN')", annotation.value());
    }
}
