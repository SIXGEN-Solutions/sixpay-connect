package com.sixpay.administration.infrastructure.vault;

import com.sixpay.administration.application.port.output.M2mRotationVaultPort;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Configuration;

import java.net.URI;

/** Local-only composition; absent entirely when the MVP rotation flag is false. */
@Configuration(proxyBeanMethods = false)
@ConditionalOnProperty(prefix = "sixpay.administration.m2m-rotation", name = "enabled", havingValue = "true")
public class HashicorpVaultM2mRotationConfiguration {
    @Bean
    M2mRotationVaultPort m2mRotationVaultPort(
            @Value("${sixpay.administration.m2m-rotation.vault.address:}") String address,
            @Value("${sixpay.administration.m2m-rotation.vault.mount:}") String mount,
            @Value("${sixpay.administration.m2m-rotation.vault.prefix:}") String prefix,
            @Value("${sixpay.administration.m2m-rotation.vault.role-id:}") String roleId,
            @Value("${sixpay.administration.m2m-rotation.vault.secret-id:}") String secretId) {
        try {
            return new HashicorpVaultM2mRotationAdapter(URI.create(address), mount, prefix, roleId, secretId);
        } catch (IllegalArgumentException ex) {
            throw new IllegalStateException("Invalid M2M Vault configuration");
        }
    }
}
