package com.opspilot.identity.oidc;

import tools.jackson.databind.JsonNode;
import io.jsonwebtoken.Claims;
import io.jsonwebtoken.Header;
import io.jsonwebtoken.Jws;
import io.jsonwebtoken.JwtException;
import io.jsonwebtoken.Jwts;
import io.jsonwebtoken.ProtectedHeader;
import io.jsonwebtoken.security.Jwk;
import io.jsonwebtoken.security.JwkSet;
import io.jsonwebtoken.security.Jwks;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.MediaType;
import org.springframework.stereotype.Component;
import org.springframework.util.LinkedMultiValueMap;
import org.springframework.util.MultiValueMap;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import org.springframework.web.client.RestClientResponseException;
import org.springframework.http.client.SimpleClientHttpRequestFactory;
import org.springframework.web.util.UriComponentsBuilder;

import java.security.Key;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.security.PublicKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.HexFormat;
import java.util.Map;

/**
 * Server-side OpenID Connect client: discovery, authorization URL, code
 * exchange, and ID-token verification against the provider's JWKS.
 *
 * <p>Only RSA and EC signatures are accepted. The signed token must match the
 * configured issuer and client id, be within its validity window (with a small
 * clock skew), and carry the nonce generated for this login.</p>
 */
@Component
public class OidcProviderClient {

    private static final Logger log = LoggerFactory.getLogger(OidcProviderClient.class);

    private final OidcProperties properties;
    private final Clock clock;
    private final RestClient http;

    private volatile Discovery discovery;
    private volatile Instant discoveryExpiresAt = Instant.EPOCH;
    private volatile Map<String, PublicKey> verificationKeys = Map.of();
    private volatile Instant keysExpiresAt = Instant.EPOCH;

    public OidcProviderClient(OidcProperties properties, Clock clock) {
        this.properties = properties;
        this.clock = clock;
        SimpleClientHttpRequestFactory requestFactory = new SimpleClientHttpRequestFactory();
        requestFactory.setConnectTimeout((int) properties.getConnectTimeout().toMillis());
        requestFactory.setReadTimeout((int) properties.getReadTimeout().toMillis());
        this.http = RestClient.builder().requestFactory(requestFactory).build();
    }

    public String issuer() {
        return discovery().issuer();
    }

    public String authorizationUrl(String state, String nonce, String codeChallenge) {
        return UriComponentsBuilder.fromUriString(discovery().authorizationEndpoint())
                .queryParam("response_type", "code")
                .queryParam("client_id", properties.getClientId())
                .queryParam("redirect_uri", properties.getRedirectUri())
                .queryParam("scope", properties.getScopes())
                .queryParam("state", state)
                .queryParam("nonce", nonce)
                .queryParam("code_challenge", codeChallenge)
                .queryParam("code_challenge_method", "S256")
                .encode()
                .build()
                .toUriString();
    }

    /** Exchanges an authorization code and returns the raw ID token. */
    public String exchangeCode(String code, String codeVerifier) {
        MultiValueMap<String, String> form = new LinkedMultiValueMap<>();
        form.add("grant_type", "authorization_code");
        form.add("code", code);
        form.add("redirect_uri", properties.getRedirectUri());
        form.add("client_id", properties.getClientId());
        form.add("client_secret", properties.getClientSecret());
        form.add("code_verifier", codeVerifier);
        try {
            JsonNode body = http.post()
                    .uri(discovery().tokenEndpoint())
                    .contentType(MediaType.APPLICATION_FORM_URLENCODED)
                    .accept(MediaType.APPLICATION_JSON)
                    .body(form)
                    .retrieve()
                    .body(JsonNode.class);
            String idToken = body == null ? null : body.path("id_token").asText(null);
            if (idToken == null || idToken.isBlank()) {
                throw new OidcVerificationException("missing_id_token",
                        "The identity provider did not return an ID token");
            }
            return idToken;
        } catch (RestClientResponseException ex) {
            log.warn("OIDC token endpoint rejected the code exchange with status {}",
                    ex.getStatusCode().value());
            throw new OidcVerificationException("token_exchange_failed",
                    "The identity provider rejected the sign-in", ex);
        } catch (RestClientException ex) {
            log.warn("OIDC token endpoint is unreachable: {}", ex.getMessage());
            throw new OidcVerificationException("provider_unavailable",
                    "The identity provider is unavailable", ex);
        }
    }

    /**
     * Verifies signature, issuer, audience, validity window, and nonce, then
     * returns the claims OpsPilot needs.
     */
    public IdTokenClaims verifyIdToken(String idToken, String expectedNonceHash) {
        String issuer = discovery().issuer();
        try {
            Jws<Claims> parsed = Jwts.parser()
                    .keyLocator(this::locateKey)
                    .requireIssuer(issuer)
                    .requireAudience(properties.getClientId())
                    .clockSkewSeconds(properties.getClockSkew().toSeconds())
                    .build()
                    .parseSignedClaims(idToken);
            Claims claims = parsed.getPayload();
            if (!nonceMatches(claims.get("nonce", String.class), expectedNonceHash)) {
                throw new OidcVerificationException("invalid_nonce",
                        "The identity provider response did not match this sign-in");
            }
            String subject = claims.getSubject();
            if (subject == null || subject.isBlank()) {
                throw new OidcVerificationException("missing_subject",
                        "The identity provider did not identify the user");
            }
            boolean emailVerified = Boolean.TRUE.equals(claims.get("email_verified", Boolean.class));
            String email = claims.get("email", String.class);
            if (properties.isRequireVerifiedEmail() && (email == null || !emailVerified)) {
                throw new OidcVerificationException("unverified_email",
                        "The identity provider has not verified this email address");
            }
            String tenant = claims.get(properties.getTenantClaim(), String.class);
            String hostedDomain = claims.get(properties.getHostedDomainClaim(), String.class);
            String localPart = email == null || email.isBlank() ? null
                    : email.substring(0, email.indexOf('@') > 0 ? email.indexOf('@') : email.length());
            String displayName = firstNonBlank(claims.get("name", String.class),
                    claims.get("preferred_username", String.class), localPart);
            return new IdTokenClaims(issuer, subject, email, emailVerified, displayName, tenant,
                    hostedDomain, toInstant(claims.getIssuedAt()),
                    toInstant(claims.getExpiration()));
        } catch (OidcVerificationException ex) {
            throw ex;
        } catch (JwtException | IllegalArgumentException ex) {
            log.debug("Rejected OIDC ID token: {}", ex.getMessage());
            throw new OidcVerificationException("invalid_id_token",
                    "The identity provider returned an invalid token", ex);
        }
    }

    private Key locateKey(Header header) {
        String algorithm = header.getAlgorithm();
        if (algorithm == null || algorithm.equalsIgnoreCase("none")
                || algorithm.startsWith("HS")) {
            throw new OidcVerificationException("unsupported_algorithm",
                    "The identity provider used an unsupported signing algorithm");
        }
        String keyId = header instanceof ProtectedHeader protectedHeader
                ? protectedHeader.getKeyId() : null;
        PublicKey key = findKey(keyId, false);
        if (key == null) {
            key = findKey(keyId, true);
        }
        if (key == null) {
            throw new OidcVerificationException("unknown_signing_key",
                    "The identity provider used an unknown signing key");
        }
        return key;
    }

    private PublicKey findKey(String keyId, boolean forceRefresh) {
        Map<String, PublicKey> keys = forceRefresh ? fetchKeys() : currentKeys();
        if (keyId == null) {
            return keys.size() == 1 ? keys.values().iterator().next() : null;
        }
        return keys.get(keyId);
    }

    private Map<String, PublicKey> currentKeys() {
        Instant now = clock.instant();
        if (now.isAfter(keysExpiresAt)) {
            return fetchKeys();
        }
        return verificationKeys;
    }

    private synchronized Map<String, PublicKey> fetchKeys() {
        Discovery current = discovery();
        try {
            String body = http.get().uri(current.jwksUri()).accept(MediaType.APPLICATION_JSON)
                    .retrieve().body(String.class);
            JwkSet set = Jwks.setParser().build().parse(body == null ? "{}" : body);
            Map<String, PublicKey> keys = new HashMap<>();
            for (Jwk<?> jwk : set.getKeys()) {
                if (jwk.toKey() instanceof PublicKey publicKey) {
                    String id = jwk.getId();
                    if (id != null && !id.isBlank()) {
                        keys.put(id, publicKey);
                    } else if (keys.isEmpty()) {
                        keys.put("", publicKey);
                    }
                }
            }
            if (keys.isEmpty()) {
                throw new OidcVerificationException("no_signing_keys",
                        "The identity provider published no usable signing keys");
            }
            this.verificationKeys = Map.copyOf(keys);
            this.keysExpiresAt = clock.instant().plus(properties.getMetadataCache());
            return this.verificationKeys;
        } catch (RestClientException | IllegalArgumentException ex) {
            log.warn("Unable to load OIDC signing keys: {}", ex.getMessage());
            throw new OidcVerificationException("provider_unavailable",
                    "The identity provider is unavailable", ex);
        }
    }

    private Discovery discovery() {
        Instant now = clock.instant();
        Discovery current = discovery;
        if (current != null && now.isBefore(discoveryExpiresAt)) {
            return current;
        }
        synchronized (this) {
            if (discovery != null && clock.instant().isBefore(discoveryExpiresAt)) {
                return discovery;
            }
            String url = properties.getIssuerUri() + "/.well-known/openid-configuration";
            try {
                JsonNode body = http.get().uri(url).accept(MediaType.APPLICATION_JSON)
                        .retrieve().body(JsonNode.class);
                String issuer = text(body, "issuer");
                String authorization = text(body, "authorization_endpoint");
                String token = text(body, "token_endpoint");
                String jwks = text(body, "jwks_uri");
                if (issuer == null || !OidcProperties.trimTrailingSlash(issuer)
                        .equals(properties.getIssuerUri())) {
                    throw new OidcVerificationException("issuer_mismatch",
                            "The identity provider metadata does not match its configured issuer");
                }
                if (authorization == null || token == null || jwks == null) {
                    throw new OidcVerificationException("invalid_metadata",
                            "The identity provider metadata is incomplete");
                }
                Discovery loaded = new Discovery(issuer, authorization, token, jwks);
                this.discovery = loaded;
                this.discoveryExpiresAt = clock.instant().plus(properties.getMetadataCache());
                this.keysExpiresAt = Instant.EPOCH;
                return loaded;
            } catch (RestClientException ex) {
                log.warn("Unable to load OIDC discovery document from {}: {}", url, ex.getMessage());
                throw new OidcVerificationException("provider_unavailable",
                        "The identity provider is unavailable", ex);
            }
        }
    }

    private String text(JsonNode node, String field) {
        if (node == null) {
            return null;
        }
        JsonNode value = node.get(field);
        return value == null || value.isNull() ? null : value.asText();
    }

    private boolean nonceMatches(String nonce, String expectedNonceHash) {
        if (nonce == null || nonce.isBlank() || expectedNonceHash == null) {
            return false;
        }
        return MessageDigest.isEqual(sha256(nonce).getBytes(java.nio.charset.StandardCharsets.US_ASCII),
                expectedNonceHash.getBytes(java.nio.charset.StandardCharsets.US_ASCII));
    }

    private String sha256(String value) {
        try {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            return HexFormat.of().formatHex(digest.digest(
                    value.getBytes(java.nio.charset.StandardCharsets.UTF_8)));
        } catch (NoSuchAlgorithmException ex) {
            throw new IllegalStateException(ex);
        }
    }

    private Instant toInstant(java.util.Date date) {
        return date == null ? null : date.toInstant();
    }

    private String firstNonBlank(String... values) {
        for (String value : values) {
            if (value != null && !value.isBlank()) {
                return value;
            }
        }
        return null;
    }

    public record Discovery(String issuer, String authorizationEndpoint, String tokenEndpoint,
                            String jwksUri) {
    }

    public record IdTokenClaims(String issuer, String subject, String email, boolean emailVerified,
                                String displayName, String tenant, String hostedDomain,
                                Instant issuedAt, Instant expiresAt) {
    }

    /** Visible for tests. */
    Duration metadataCacheTtl() {
        return properties.getMetadataCache();
    }
}
