package com.opspilot.identity.api;

import com.opspilot.identity.api.IdentityApi.UserView;

import java.time.Instant;

/** Implemented by the composition root; identity never owns the signing key. */
public interface TokenIssuer {

    String issue(UserView user, Instant now);

    long accessTokenTtlSeconds();
}
