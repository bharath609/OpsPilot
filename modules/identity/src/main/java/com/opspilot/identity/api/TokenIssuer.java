package com.opspilot.identity.api;

import com.opspilot.identity.api.IdentityApi.UserView;

import java.time.Instant;
import java.util.UUID;

/** Implemented by the composition root; identity never owns the signing key. */
public interface TokenIssuer {

    String issue(UserView user, Instant now);

    long accessTokenTtlSeconds();

    /**
     * Short-lived proof that the signed-in user re-confirmed a credential.
     * It is not an access token: it carries no roles and is only accepted by
     * the step-up guard.
     */
    String issueStepUp(UUID userId, UUID tenantId, Instant now);

    long stepUpTtlSeconds();
}
