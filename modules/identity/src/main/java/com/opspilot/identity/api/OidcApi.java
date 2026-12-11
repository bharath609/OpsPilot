package com.opspilot.identity.api;

import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

/**
 * Federated sign-in boundary used by the web layer. Implementations own the
 * provider protocol; the controller only moves redirects, cookies, and JSON.
 */
public interface OidcApi {

    boolean enabled();

    Start start(String tenantSlug);

    /**
     * Starts a flow that attaches the provider identity to an already
     * authenticated user instead of resolving a user from the email claim.
     */
    Start startLink(UUID userId);

    Callback complete(String state, String code, String browserToken);

    AuthService.LoginResult exchange(String exchangeCode);

    /** True when at least one tenant administrator has completed a federated sign-in. */
    boolean hasLinkedAdmin(UUID tenantId);

    /** Federated identities attached to the signed-in account. */
    List<LinkedIdentity> linkedIdentities(UUID userId);

    /**
     * Removes all federated identities from the signed-in account. Refused when
     * it would leave a password-less tenant without a federated administrator.
     */
    void unlink(UUID userId);

    record Start(String authorizationUrl, String browserToken, Duration stateTtl) {
    }

    /** {@code exchangeCode} is null when the callback only linked an identity. */
    record Callback(String exchangeCode, Duration ttl, boolean linked) {
    }

    record LinkedIdentity(UUID id, String issuer, String email, Instant linkedAt,
                          Instant lastLoginAt) {
    }
}
