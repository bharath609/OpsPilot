package com.opspilot.identity.oidc;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.stereotype.Component;

import java.time.Duration;

/**
 * Configuration for the single OpenID Connect provider an OpsPilot deployment
 * federates with. Discovery, JWKS, and token requests are made server-side;
 * the browser only ever sees the authorization endpoint.
 */
@Component
@ConfigurationProperties(prefix = "opspilot.oidc")
public class OidcProperties {

    /** Master switch. When false, all OIDC endpoints report that SSO is off. */
    private boolean enabled = false;

    /** Provider name shown in the sign-in UI. */
    private String providerName = "Single sign-on";

    /** Issuer identifier, for example https://login.example.com/realms/opspilot. */
    private String issuerUri;

    private String clientId;

    private String clientSecret;

    /** Exact callback registered with the provider. */
    private String redirectUri = "http://localhost:8080/api/v1/auth/oidc/callback";

    /** Where the browser lands after a successful exchange. Relative to this origin. */
    private String postLoginRedirect = "/login";

    /** Where the browser lands after linking an identity to the current account. */
    private String postLinkRedirect = "/security";

    /** Scope requested at the authorization endpoint. */
    private String scopes = "openid profile email";

    /** Claim that carries the OpsPilot tenant slug. */
    private String tenantClaim = "tenant";

    /**
     * Claim naming the hosted email domain, used only to corroborate the
     * domain fallback when the provider cannot emit a tenant claim. Google
     * Workspace emits this as {@code hd}; other providers usually omit it.
     */
    private String hostedDomainClaim = "hd";

    /** Reject ID tokens whose email has not been verified by the provider. */
    private boolean requireVerifiedEmail = true;

    /** Maximum age of an authorization request. */
    private Duration stateTtl = Duration.ofMinutes(5);

    /** Maximum age of the single-use exchange code. */
    private Duration exchangeTtl = Duration.ofMinutes(2);

    /** Cache lifetime for discovery and JWKS documents. */
    private Duration metadataCache = Duration.ofMinutes(10);

    /** Leeway applied to exp/nbf/iat checks. */
    private Duration clockSkew = Duration.ofSeconds(60);

    private Duration connectTimeout = Duration.ofSeconds(5);

    private Duration readTimeout = Duration.ofSeconds(10);

    public boolean isConfigured() {
        return enabled && hasText(issuerUri) && hasText(clientId) && hasText(clientSecret)
                && hasText(redirectUri);
    }

    private boolean hasText(String value) {
        return value != null && !value.isBlank();
    }

    public boolean isEnabled() {
        return enabled;
    }

    public void setEnabled(boolean enabled) {
        this.enabled = enabled;
    }

    public String getProviderName() {
        return providerName;
    }

    public void setProviderName(String providerName) {
        this.providerName = providerName;
    }

    public String getIssuerUri() {
        return trimTrailingSlash(issuerUri);
    }

    public void setIssuerUri(String issuerUri) {
        this.issuerUri = issuerUri;
    }

    public String getClientId() {
        return clientId;
    }

    public void setClientId(String clientId) {
        this.clientId = clientId;
    }

    public String getClientSecret() {
        return clientSecret;
    }

    public void setClientSecret(String clientSecret) {
        this.clientSecret = clientSecret;
    }

    public String getRedirectUri() {
        return redirectUri;
    }

    public void setRedirectUri(String redirectUri) {
        this.redirectUri = redirectUri;
    }

    public String getPostLoginRedirect() {
        return postLoginRedirect;
    }

    public void setPostLoginRedirect(String postLoginRedirect) {
        this.postLoginRedirect = postLoginRedirect;
    }

    public String getPostLinkRedirect() {
        return postLinkRedirect;
    }

    public void setPostLinkRedirect(String postLinkRedirect) {
        this.postLinkRedirect = postLinkRedirect;
    }

    public String getScopes() {
        return scopes;
    }

    public void setScopes(String scopes) {
        this.scopes = scopes;
    }

    public String getTenantClaim() {
        return tenantClaim;
    }

    public void setTenantClaim(String tenantClaim) {
        this.tenantClaim = tenantClaim;
    }

    public String getHostedDomainClaim() {
        return hostedDomainClaim;
    }

    public void setHostedDomainClaim(String hostedDomainClaim) {
        this.hostedDomainClaim = hostedDomainClaim;
    }

    public boolean isRequireVerifiedEmail() {
        return requireVerifiedEmail;
    }

    public void setRequireVerifiedEmail(boolean requireVerifiedEmail) {
        this.requireVerifiedEmail = requireVerifiedEmail;
    }

    public Duration getStateTtl() {
        return stateTtl;
    }

    public void setStateTtl(Duration stateTtl) {
        this.stateTtl = stateTtl;
    }

    public Duration getExchangeTtl() {
        return exchangeTtl;
    }

    public void setExchangeTtl(Duration exchangeTtl) {
        this.exchangeTtl = exchangeTtl;
    }

    public Duration getMetadataCache() {
        return metadataCache;
    }

    public void setMetadataCache(Duration metadataCache) {
        this.metadataCache = metadataCache;
    }

    public Duration getClockSkew() {
        return clockSkew;
    }

    public void setClockSkew(Duration clockSkew) {
        this.clockSkew = clockSkew;
    }

    public Duration getConnectTimeout() {
        return connectTimeout;
    }

    public void setConnectTimeout(Duration connectTimeout) {
        this.connectTimeout = connectTimeout;
    }

    public Duration getReadTimeout() {
        return readTimeout;
    }

    public void setReadTimeout(Duration readTimeout) {
        this.readTimeout = readTimeout;
    }

    static String trimTrailingSlash(String value) {
        if (value == null) {
            return null;
        }
        String trimmed = value.trim();
        while (trimmed.endsWith("/")) {
            trimmed = trimmed.substring(0, trimmed.length() - 1);
        }
        return trimmed;
    }
}
