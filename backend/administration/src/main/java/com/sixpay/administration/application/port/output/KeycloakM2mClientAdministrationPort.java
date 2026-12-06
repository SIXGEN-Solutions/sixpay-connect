package com.sixpay.administration.application.port.output;

import com.sixpay.administration.application.model.KeycloakM2mClientView;
import java.util.Optional;

/** Outbound provider boundary; no SIXPAY REST endpoint is introduced. */
public interface KeycloakM2mClientAdministrationPort {
    Optional<KeycloakM2mClientView> findExact(String clientId);
    /** Read-only confirmation of managed ownership and restricted scopes. */
    boolean isOwnedEnabledAndScopeRestricted(String clientId);
    /** Read-only audience and restricted-client configuration verification. */
    default boolean isAudienceCompliant(String clientId) { return false; }
    KeycloakM2mClientView createDisabled(String clientId);
    KeycloakM2mClientView disable(String clientId);
    KeycloakM2mClientView enable(String clientId);
}
