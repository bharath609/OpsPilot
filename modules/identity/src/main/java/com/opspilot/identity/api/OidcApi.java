package com.opspilot.identity.api;

import java.time.Duration;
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

    record Start(String authorizationUrl, String browserToken, Duration stateTtl) {
    }

    /** {@code exchangeCode} is null when the callback only linked an identity. */
    record Callback(String exchangeCode, Duration ttl, boolean linked) {
    }
}
