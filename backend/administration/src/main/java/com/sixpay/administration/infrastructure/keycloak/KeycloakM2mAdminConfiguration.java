package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.KeycloakM2mClientAdministrationPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;

/** Disabled by default; credential is injected at runtime, never defined in SCM. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
public class KeycloakM2mAdminConfiguration {
    @Bean
    KeycloakM2mClientAdministrationAdapter keycloakM2mClientAdministrationPort(
            @Value("${sixpay.administration.keycloak.base-url:}") String baseUrl,
            @Value("${sixpay.administration.keycloak.realm:}") String realm,
            @Value("${sixpay.administration.keycloak.admin-client-id:}") String clientId,
            @Value("${sixpay.administration.keycloak.admin-client-secret:}") String secret,
            @Value("${sixpay.administration.keycloak.audience:${SIXPAY_M2M_AUDIENCE:sixpay-api}}") String audience) {
        URI uri;
        try { uri = URI.create(baseUrl); }
        catch (IllegalArgumentException ex) {
            throw new KeycloakM2mAdminException(KeycloakM2mAdminException.Category.INVALID_CONFIGURATION);
        }
        return new KeycloakM2mClientAdministrationAdapter(
                new KeycloakM2mAdminSettings(uri, realm, clientId, secret, audience));
    }
    @Bean
    com.sixpay.administration.application.port.output.KeycloakM2mRevocationConfinementPort
            keycloakM2mRevocationConfinementPort(KeycloakM2mClientAdministrationAdapter clients,
                    org.springframework.beans.factory.ObjectProvider<com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort> sources) {
        var candidates = sources.orderedStream().toList();
        // No production/trust source is implied by bean presence. Zero or ambiguous sources fail closed.
        com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort independent =
                candidates.size() == 1 ? candidates.getFirst() : check -> java.util.Optional.empty();
        return clients.revocationConfinement(independent);
    }

    @Bean
    @ConditionalOnProperty(prefix = "sixpay.administration.m2m-rotation", name = "enabled", havingValue = "true")
    com.sixpay.administration.application.port.output.KeycloakM2mSecretRotationPort
            keycloakM2mSecretRotationPort(
                    @Value("${sixpay.administration.keycloak.base-url:}") String baseUrl,
                    @Value("${sixpay.administration.keycloak.realm:}") String realm,
                    @Value("${sixpay.administration.keycloak.admin-client-id:}") String clientId,
                    @Value("${sixpay.administration.keycloak.admin-client-secret:}") String secret,
                    KeycloakM2mClientAdministrationPort clients) {
        return new KeycloakM2mSecretRotationAdapter(
                new KeycloakM2mAdminSettings(URI.create(baseUrl), realm, clientId, secret), clients);
    }

}
