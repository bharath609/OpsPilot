package com.opspilot.app.oidc;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import io.jsonwebtoken.Jwts;
import tools.jackson.databind.ObjectMapper;

import java.io.IOException;
import java.io.OutputStream;
import java.math.BigInteger;
import java.net.InetSocketAddress;
import java.net.URLDecoder;
import java.nio.charset.StandardCharsets;
import java.security.KeyPair;
import java.security.KeyPairGenerator;
import java.security.MessageDigest;
import java.security.interfaces.RSAPublicKey;
import java.time.Instant;
import java.util.Base64;
import java.util.Date;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Minimal OpenID Connect provider for integration tests. It publishes
 * discovery and JWKS documents, validates PKCE and client credentials, and
 * signs ID tokens with a throw-away RSA key.
 *
 * <p>Endpoint paths deliberately match Keycloak's so the same discovery code
 * path is exercised against a real-world layout.</p>
 */
final class MockOidcServer {

    static final String CLIENT_ID = "opspilot-api";
    static final String CLIENT_SECRET = "test-oidc-secret";
    static final String KEY_ID = "test-key";

    /**
     * One authorization code, with the identity the provider will assert for
     * it. Tests mutate the identity fields to exercise rejection paths.
     */
    record TokenSpec(String subject, String email, boolean emailVerified, String tenant,
                     String hostedDomain, String nonce, String challenge, Instant expiresAt,
                     String issuerOverride, boolean unsigned) {
    }

    private final HttpServer server;
    private final KeyPair keyPair;
    private final String issuer;
    private final ObjectMapper json = new ObjectMapper();
    private final Map<String, TokenSpec> specs = new ConcurrentHashMap<>();

    private MockOidcServer() {
        try {
            this.server = HttpServer.create(new InetSocketAddress("127.0.0.1", 0), 0);
            this.issuer = "http://127.0.0.1:" + server.getAddress().getPort() + "/realms/test";
            KeyPairGenerator generator = KeyPairGenerator.getInstance("RSA");
            generator.initialize(2048);
            this.keyPair = generator.generateKeyPair();
            server.createContext("/realms/test/.well-known/openid-configuration", this::discovery);
            server.createContext("/realms/test/protocol/openid-connect/certs", this::jwks);
            server.createContext("/realms/test/protocol/openid-connect/token", this::token);
            server.createContext("/realms/test/protocol/openid-connect/auth", this::authorize);
            server.start();
        } catch (Exception ex) {
            throw new IllegalStateException("Unable to start the mock identity provider", ex);
        }
    }

    static MockOidcServer start() {
        return new MockOidcServer();
    }

    String issuer() {
        return issuer;
    }

    void issue(String code, TokenSpec spec) {
        specs.put(code, spec);
    }

    void stop() {
        server.stop(0);
    }

    private void discovery(HttpExchange exchange) throws IOException {
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("issuer", issuer);
        body.put("authorization_endpoint", issuer + "/protocol/openid-connect/auth");
        body.put("token_endpoint", issuer + "/protocol/openid-connect/token");
        body.put("jwks_uri", issuer + "/protocol/openid-connect/certs");
        respond(exchange, 200, json.writeValueAsString(body));
    }

    /** Only reached if a test accidentally follows the redirect. */
    private void authorize(HttpExchange exchange) throws IOException {
        respond(exchange, 200, "<html><body>mock authorization endpoint</body></html>");
    }

    private void jwks(HttpExchange exchange) throws IOException {
        RSAPublicKey publicKey = (RSAPublicKey) keyPair.getPublic();
        Map<String, Object> key = new LinkedHashMap<>();
        key.put("kty", "RSA");
        key.put("use", "sig");
        key.put("alg", "RS256");
        key.put("kid", KEY_ID);
        key.put("n", base64Url(unsigned(publicKey.getModulus())));
        key.put("e", base64Url(unsigned(publicKey.getPublicExponent())));
        respond(exchange, 200, json.writeValueAsString(Map.of("keys", List.of(key))));
    }

    private void token(HttpExchange exchange) throws IOException {
        if (!"POST".equalsIgnoreCase(exchange.getRequestMethod())) {
            respond(exchange, 405, "{}");
            return;
        }
        Map<String, String> form = parseQuery(new String(exchange.getRequestBody()
                .readAllBytes(), StandardCharsets.UTF_8));
        if (!CLIENT_ID.equals(form.get("client_id"))
                || !CLIENT_SECRET.equals(form.get("client_secret"))
                || !"authorization_code".equals(form.get("grant_type"))) {
            respond(exchange, 400, "{\"error\":\"invalid_client\"}");
            return;
        }
        String code = form.get("code");
        TokenSpec spec = code == null ? null : specs.remove(code);
        if (spec == null) {
            respond(exchange, 400, "{\"error\":\"invalid_grant\"}");
            return;
        }
        String verifier = form.get("code_verifier");
        if (verifier == null || !challenge(verifier).equals(spec.challenge())) {
            respond(exchange, 400,
                    "{\"error\":\"invalid_grant\",\"error_description\":\"PKCE failure\"}");
            return;
        }
        String idToken = spec.unsigned() ? unsignedToken(spec) : signedToken(spec);
        respond(exchange, 200, json.writeValueAsString(Map.of(
                "access_token", "provider-access-token",
                "token_type", "Bearer",
                "expires_in", 300,
                "id_token", idToken)));
    }

    private String signedToken(TokenSpec spec) {
        return Jwts.builder()
                .header().keyId(KEY_ID).and()
                .issuer(spec.issuerOverride() == null ? issuer : spec.issuerOverride())
                .audience().add(CLIENT_ID).and()
                .subject(spec.subject())
                .issuedAt(Date.from(Instant.now()))
                .expiration(Date.from(spec.expiresAt()))
                .claim("nonce", spec.nonce())
                .claim("email", spec.email())
                .claim("email_verified", spec.emailVerified())
                .claim("tenant", spec.tenant())
                .claim("hd", spec.hostedDomain())
                .claim("name", "Federated User")
                .signWith(keyPair.getPrivate(), Jwts.SIG.RS256)
                .compact();
    }

    /** A KJWT with alg=none; OpsPilot must reject it before trusting claims. */
    private String unsignedToken(TokenSpec spec) {
        Map<String, Object> claims = new HashMap<>();
        claims.put("iss", issuer);
        claims.put("aud", CLIENT_ID);
        claims.put("sub", spec.subject());
        claims.put("iat", Instant.now().getEpochSecond());
        claims.put("exp", spec.expiresAt().getEpochSecond());
        claims.put("nonce", spec.nonce());
        claims.put("email", spec.email());
        claims.put("email_verified", true);
        claims.put("tenant", spec.tenant());
        claims.put("hd", spec.hostedDomain());
        return base64Url("{\"alg\":\"none\",\"typ\":\"JWT\"}".getBytes(StandardCharsets.UTF_8))
                + "." + base64Url(json.writeValueAsString(claims).getBytes(StandardCharsets.UTF_8))
                + ".";
    }

    private void respond(HttpExchange exchange, int status, String body) throws IOException {
        byte[] bytes = body.getBytes(StandardCharsets.UTF_8);
        exchange.getResponseHeaders().set("Content-Type",
                body.startsWith("<html>") ? "text/html" : "application/json");
        exchange.sendResponseHeaders(status, bytes.length);
        try (OutputStream output = exchange.getResponseBody()) {
            output.write(bytes);
        }
    }

    private static String challenge(String verifier) {
        try {
            byte[] digest = MessageDigest.getInstance("SHA-256")
                    .digest(verifier.getBytes(StandardCharsets.US_ASCII));
            return base64Url(digest);
        } catch (Exception ex) {
            throw new IllegalStateException(ex);
        }
    }

    private static String base64Url(byte[] bytes) {
        return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes);
    }

    private static byte[] unsigned(BigInteger value) {
        byte[] bytes = value.toByteArray();
        if (bytes.length > 1 && bytes[0] == 0) {
            byte[] trimmed = new byte[bytes.length - 1];
            System.arraycopy(bytes, 1, trimmed, 0, trimmed.length);
            return trimmed;
        }
        return bytes;
    }

    static Map<String, String> parseQuery(String raw) {
        Map<String, String> values = new HashMap<>();
        if (raw == null || raw.isBlank()) {
            return values;
        }
        for (String pair : raw.split("&")) {
            int separator = pair.indexOf('=');
            if (separator < 0) {
                continue;
            }
            values.put(URLDecoder.decode(pair.substring(0, separator), StandardCharsets.UTF_8),
                    URLDecoder.decode(pair.substring(separator + 1), StandardCharsets.UTF_8));
        }
        return values;
    }
}
