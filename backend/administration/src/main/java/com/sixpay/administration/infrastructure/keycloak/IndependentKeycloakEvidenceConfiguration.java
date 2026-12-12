package com.sixpay.administration.infrastructure.keycloak;

import com.sixpay.administration.application.port.output.IndependentKeycloakVisibilityPort;
import com.sixpay.administration.infrastructure.keycloak.IndependentKeycloakCorroborationAdapter.TrustSource;
import org.springframework.beans.factory.ObjectProvider;
import org.springframework.boot.autoconfigure.condition.ConditionalOnBean;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;
import org.springframework.core.env.Environment;
import java.net.URI;
import java.nio.file.Path;
import java.util.Arrays;
import java.util.Base64;

/** Local composition only. No concrete TrustSource is installed by this configuration. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.administration.keycloak", name = "enabled", havingValue = "true")
public class IndependentKeycloakEvidenceConfiguration {
    @Bean
    @ConditionalOnProperty(prefix = "sixpay.administration.m2m-recovery", name = "maintenance-enabled", havingValue = "true")
    @ConditionalOnBean(TrustSource.class)
    IndependentKeycloakVisibilityPort independentKeycloakEvidence(Environment environment,
            ObjectProvider<TrustSource> sources) {
        var candidates = sources.orderedStream().toList();
        if (candidates.size() != 1) throw invalid();
        byte[] key = null;
        try {
            String prefix = "sixpay.administration.keycloak.";
            String recovery = "sixpay.administration.m2m-recovery.";
            String runtime = environment.getRequiredProperty(prefix + "admin-client-id");
            var settings = new KeycloakM2mAdminSettings(
                    URI.create(environment.getRequiredProperty(prefix + "base-url")),
                    environment.getRequiredProperty(prefix + "realm"),
                    environment.getRequiredProperty(recovery + "verifier-client-id"),
                    environment.getRequiredProperty(recovery + "verifier-client-secret"));
            key = Base64.getDecoder().decode(environment.getRequiredProperty(recovery + "evidence-hmac-key"));
            var retention = new LocalCorroborationEvidenceRetention(
                    Path.of(environment.getRequiredProperty(recovery + "evidence-directory")), key);
            return new IndependentKeycloakCorroborationAdapter(settings, runtime, candidates.getFirst(), retention);
        } catch (RuntimeException ex) { throw invalid(); }
        finally { if (key != null) Arrays.fill(key, (byte) 0); }
    }
    private static IllegalStateException invalid() {
        return new IllegalStateException("Invalid local independent IAM evidence configuration");
    }
}
