package com.sixpay.administration.infrastructure.keycloak;

import org.junit.jupiter.api.Test;
import java.net.URI;
import static org.junit.jupiter.api.Assertions.*;

class KeycloakM2mAdminSettingsTest {
    @Test void rejectsRemoteHttpAndMissingSecret() {
        assertThrows(KeycloakM2mAdminException.class, () ->
                new KeycloakM2mAdminSettings(URI.create("http://keycloak.example:8180"),
                        "sandbox", "admin", "secret"));
        assertThrows(KeycloakM2mAdminException.class, () ->
                new KeycloakM2mAdminSettings(URI.create("https://keycloak.example"),
                        "sandbox", "admin", ""));
    }
    @Test void neverPrintsSecret() {
        var settings = new KeycloakM2mAdminSettings(URI.create("http://127.0.0.1:8180"),
                "sandbox", "admin", "sensitive-value");
        assertFalse(settings.toString().contains("sensitive-value"));
    }
}
