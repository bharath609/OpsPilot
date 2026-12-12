package com.opspilot.app.oidc;

import com.opspilot.common.error.ApiException;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.organization.api.OrganizationApi;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;

import java.net.URI;
import java.net.URLEncoder;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * Full browser-facing OIDC flow against a mock provider: start, provider
 * callback, single-use exchange, and OpsPilot session. Each rejection test
 * targets one rule from ADR 0008 so a regression names the rule it broke.
 */
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@ActiveProfiles("test")
class OidcFlowIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";
    private static final MockOidcServer IDP = MockOidcServer.start();
    private static final HttpClient HTTP = HttpClient.newBuilder()
            .followRedirects(HttpClient.Redirect.NEVER)
            .build();

    @DynamicPropertySource
    static void oidcProperties(DynamicPropertyRegistry registry) {
        registry.add("opspilot.oidc.enabled", () -> true);
        registry.add("opspilot.oidc.provider-name", () -> "Test Identity Provider");
        registry.add("opspilot.oidc.issuer-uri", IDP::issuer);
        registry.add("opspilot.oidc.client-id", () -> MockOidcServer.CLIENT_ID);
        registry.add("opspilot.oidc.client-secret", () -> MockOidcServer.CLIENT_SECRET);
        registry.add("opspilot.oidc.redirect-uri",
                () -> "http://localhost:8080/api/v1/auth/oidc/callback");
    }

    @AfterAll
    static void stopProvider() {
        IDP.stop();
    }

    @LocalServerPort
    private int port;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private OrganizationApi organization;

    @Autowired
    private IdentityApi identity;

    @Test
    void autoProvisionedUserReceivesAnOpsPilotSession() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        String email = "sso-user-" + suffix + "@example.test";
        Flow flow = begin(tenant.slug());

        HttpResponse<String> callback = callback(flow,
                issue(flow, tenant.slug(), "subject-" + suffix, email, true));
        JsonNode session = exchange(ssoCode(callback));

        assertFalse(session.get("accessToken").asText().isBlank());
        assertEquals(email, session.at("/user/email").asText());
        assertEquals(tenant.slug(), session.at("/user/tenantSlug").asText());
        assertTrue(session.at("/user/roles").toString().contains("EMPLOYEE"),
                "auto-provisioned users get the tenant default role");

        JsonNode me = me(session.get("accessToken").asText());
        assertEquals(email, me.get("email").asText());
    }

    @Test
    void authorizationStateAndExchangeCodeAreSingleUse() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        Flow flow = begin(tenant.slug());
        String code = issue(flow, tenant.slug(), "subject-" + suffix,
                "replay-" + suffix + "@example.test", true);

        String ssoCode = ssoCode(callback(flow, code));
        assertNotNull(exchange(ssoCode).get("accessToken"));

        assertEquals("invalid_state", ssoError(callback(flow, code)),
                "a consumed state must not authorize a second callback");

        HttpResponse<String> replayed = postJson("/api/v1/auth/oidc/exchange",
                Map.of("code", ssoCode), null, Map.of());
        assertEquals(401, replayed.statusCode(),
                "a consumed exchange code must not mint a second session");
    }

    @Test
    void nonceMismatchIsRejected() throws Exception {
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        Flow flow = begin(tenant.slug());
        String code = "code-" + UUID.randomUUID();
        IDP.issue(code, new MockOidcServer.TokenSpec("subject-" + UUID.randomUUID(),
                "nonce-" + UUID.randomUUID() + "@example.test", true, tenant.slug(), null,
                "not-the-issued-nonce", flow.challenge(), Instant.now().plusSeconds(300),
                null, false));

        assertEquals("invalid_nonce", ssoError(callback(flow, code)));
    }

    @Test
    void tenantClaimMustMatchTheTenantThatStartedTheFlow() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        Flow flow = begin(tenant.slug());
        String code = issue(flow, "some-other-tenant", "subject-" + suffix,
                "cross-tenant-" + suffix + "@example.test", true);

        assertEquals("tenant_mismatch", ssoError(callback(flow, code)));
    }

    @Test
    void emailDomainFallbackProvisionsWhenTheProviderCannotEmitATenantClaim() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "fallback-" + suffix + ".test";
        OrganizationApi.TenantView tenant =
                tenantWithDomain(OrganizationApi.SsoMode.AUTO_PROVISION, domain);
        String email = "user-" + suffix + "@" + domain;
        Flow flow = begin(tenant.slug());

        JsonNode session = exchange(ssoCode(callback(flow,
                issueWithoutTenant(flow, email, true, domain))));

        assertEquals(email, session.at("/user/email").asText(),
                "a verified email in the configured domain routes to the tenant");
        assertEquals(tenant.slug(), session.at("/user/tenantSlug").asText());
    }

    @Test
    void emailDomainFallbackRejectsAnotherDomain() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "allowed-" + suffix + ".test";
        OrganizationApi.TenantView tenant =
                tenantWithDomain(OrganizationApi.SsoMode.AUTO_PROVISION, domain);
        Flow flow = begin(tenant.slug());

        assertEquals("tenant_mismatch", ssoError(callback(flow,
                issueWithoutTenant(flow, "user-" + suffix + "@elsewhere.test", true, null))));
    }

    @Test
    void emailDomainFallbackRejectsADisagreeingHostedDomain() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "hosted-" + suffix + ".test";
        OrganizationApi.TenantView tenant =
                tenantWithDomain(OrganizationApi.SsoMode.AUTO_PROVISION, domain);
        Flow flow = begin(tenant.slug());

        assertEquals("tenant_mismatch", ssoError(callback(flow,
                issueWithoutTenant(flow, "user-" + suffix + "@" + domain, true,
                        "attacker-" + suffix + ".test"))));
    }

    @Test
    void anExplicitTenantClaimIsNeverOverriddenByTheEmailDomain() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "explicit-" + suffix + ".test";
        OrganizationApi.TenantView tenant =
                tenantWithDomain(OrganizationApi.SsoMode.AUTO_PROVISION, domain);
        Flow flow = begin(tenant.slug());

        String code = issue(flow, "some-other-tenant", "subject-" + suffix,
                "user-" + suffix + "@" + domain, true);
        assertEquals("tenant_mismatch", ssoError(callback(flow, code)),
                "an explicit claim must not fall back to the email domain");
    }

    @Test
    void twoTenantsCannotClaimTheSameEmailDomain() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String domain = "shared-" + suffix + ".test";
        tenantWithDomain(OrganizationApi.SsoMode.AUTO_PROVISION, domain);
        OrganizationApi.TenantView second = organization.createTenant(
                "sso-second-" + suffix, "SSO Second " + suffix, "BUSINESS");

        ApiException conflict = assertThrows(ApiException.class, () ->
                organization.setSsoPolicy(second.id(), OrganizationApi.SsoMode.AUTO_PROVISION,
                        "EMPLOYEE", true, domain));
        assertTrue(conflict.getMessage().contains("already claimed"),
                conflict.getMessage());
    }

    @Test
    void unverifiedProviderEmailIsRejected() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        Flow flow = begin(tenant.slug());
        String code = issue(flow, tenant.slug(), "subject-" + suffix,
                "unverified-" + suffix + "@example.test", false);

        assertEquals("unverified_email", ssoError(callback(flow, code)));
    }

    @Test
    void unsignedIdTokenIsRejected() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        Flow flow = begin(tenant.slug());
        String code = "code-" + UUID.randomUUID();
        IDP.issue(code, new MockOidcServer.TokenSpec("subject-" + suffix,
                "unsigned-" + suffix + "@example.test", true, tenant.slug(), null, flow.nonce(),
                flow.challenge(), Instant.now().plusSeconds(300), null, true));

        assertEquals("invalid_id_token", ssoError(callback(flow, code)));
    }

    @Test
    void autoProvisionNeverClaimsAnExistingLocalAccount() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.AUTO_PROVISION);
        String email = "existing-" + suffix + "@example.test";
        identity.createUser(tenant.id(), email, "Existing User", PASSWORD, Set.of("EMPLOYEE"));

        Flow flow = begin(tenant.slug());
        assertEquals("link_required",
                ssoError(callback(flow,
                        issue(flow, tenant.slug(), "subject-" + suffix, email, true))),
                "a matching email claim must never link an existing account on its own");
    }

    @Test
    void linkOnlyRejectsUnknownIdentitiesUntilAnAccountIsLinked() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.LINK_ONLY);
        String email = "linked-" + suffix + "@example.test";
        identity.createUser(tenant.id(), email, "Linked User", PASSWORD, Set.of("EMPLOYEE"));
        String subject = "subject-" + suffix;

        Flow first = begin(tenant.slug());
        assertEquals("link_required",
                ssoError(callback(first, issue(first, tenant.slug(), subject, email, true))),
                "link-only tenants must not provision on first sight");

        // The account owner proves control with a password, then explicitly links.
        String token = passwordLogin(tenant.slug(), email);
        HttpResponse<String> linked = linkAccount(token, tenant.slug(), subject, email);
        assertEquals("/security?sso_linked=1", location(linked), location(linked));

        Flow second = begin(tenant.slug());
        String ssoCode = ssoCode(callback(second,
                issue(second, tenant.slug(), subject, email, true)));
        assertEquals(email, exchange(ssoCode).at("/user/email").asText(),
                "a linked identity works in link-only mode without provisioning");
    }

    @Test
    void linkedIdentitiesCanBeListedAndUnlinked() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.LINK_ONLY);
        String email = "unlink-" + suffix + "@example.test";
        String subject = "subject-" + suffix;
        identity.createUser(tenant.id(), email, "Unlink User", PASSWORD, Set.of("ADMIN"));
        String token = passwordLogin(tenant.slug(), email);

        HttpResponse<String> empty = get("/api/v1/auth/oidc/link", token, Map.of());
        assertEquals(200, empty.statusCode(), empty.body());
        assertEquals(0, json.readTree(empty.body()).size(), empty.body());

        assertEquals("/security?sso_linked=1",
                location(linkAccount(token, tenant.slug(), subject, email)));

        HttpResponse<String> listed = get("/api/v1/auth/oidc/link", token, Map.of());
        assertEquals(200, listed.statusCode(), listed.body());
        assertEquals(1, json.readTree(listed.body()).size(), listed.body());
        assertEquals(email, json.readTree(listed.body()).at("/0/email").asText());

        HttpResponse<String> removed = delete("/api/v1/auth/oidc/link", token);
        assertEquals(204, removed.statusCode(), removed.body());

        assertEquals(0, json.readTree(get("/api/v1/auth/oidc/link", token, Map.of()).body())
                .size(), "unlinking must detach the provider identity");

        Flow afterUnlink = begin(tenant.slug());
        assertEquals("link_required",
                ssoError(callback(afterUnlink, issue(afterUnlink, tenant.slug(), subject,
                        email, true))),
                "an unlinked identity must not sign in until it is linked again");

        HttpResponse<String> audit = get("/api/v1/audit-events?limit=10", token, Map.of());
        assertTrue(audit.body().contains("auth.oidc.unlink"),
                "unlinking must be audited: " + audit.body());
    }

    @Test
    void unlinkingTheLastFederatedAdministratorIsRefusedWhenPasswordsAreOff() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = tenant(OrganizationApi.SsoMode.LINK_ONLY);
        String firstEmail = "last-admin-" + suffix + "@example.test";
        String secondEmail = "second-admin-" + suffix + "@example.test";
        String firstSubject = "last-subject-" + suffix;
        String secondSubject = "second-subject-" + suffix;
        identity.createUser(tenant.id(), firstEmail, "First Admin", PASSWORD, Set.of("ADMIN"));
        identity.createUser(tenant.id(), secondEmail, "Second Admin", PASSWORD, Set.of("ADMIN"));
        String firstToken = passwordLogin(tenant.slug(), firstEmail);
        String secondToken = passwordLogin(tenant.slug(), secondEmail);
        linkAccount(firstToken, tenant.slug(), firstSubject, firstEmail);
        linkAccount(secondToken, tenant.slug(), secondSubject, secondEmail);

        signIn(tenant.slug(), firstSubject, firstEmail);
        signIn(tenant.slug(), secondSubject, secondEmail);

        HttpResponse<String> locked = putSsoPolicy(firstToken, Map.of(
                "mode", "LINK_ONLY", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", false));
        assertEquals(200, locked.statusCode(), locked.body());

        assertEquals(204, delete("/api/v1/auth/oidc/link", firstToken).statusCode(),
                "unlinking is allowed while another federated administrator exists");

        HttpResponse<String> refused = delete("/api/v1/auth/oidc/link", secondToken);
        assertEquals(400, refused.statusCode(),
                "the last federated administrator must not strand a password-less tenant");
        assertTrue(refused.body().contains("another administrator"), refused.body());
    }

    @Test
    void disablingPasswordsRequiresALinkedAdministrator() throws Exception {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView tenant = organization.createTenant(
                "guard-" + suffix, "Guard " + suffix, "BUSINESS");
        String adminEmail = "guard-admin-" + suffix + "@example.test";
        String employeeEmail = "guard-employee-" + suffix + "@example.test";
        identity.createUser(tenant.id(), adminEmail, "Guard Admin", PASSWORD, Set.of("ADMIN"));
        identity.createUser(tenant.id(), employeeEmail, "Guard Employee", PASSWORD,
                Set.of("EMPLOYEE"));

        String adminToken = passwordLogin(tenant.slug(), adminEmail);
        String employeeToken = passwordLogin(tenant.slug(), employeeEmail);

        HttpResponse<String> forbidden = putJson("/api/v1/tenant/sso-policy", Map.of(
                "mode", "AUTO_PROVISION", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", true), employeeToken);
        assertEquals(403, forbidden.statusCode(),
                "only administrators may change the federation policy");

        String fallbackDomain = "Guard-" + suffix + ".Test";
        Map<String, Object> enabledPolicy = Map.of(
                "mode", "AUTO_PROVISION", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", true, "emailDomain", fallbackDomain);
        HttpResponse<String> noConfirmation = putJson("/api/v1/tenant/sso-policy",
                enabledPolicy, adminToken);
        assertEquals(403, noConfirmation.statusCode(),
                "a sensitive policy change must be confirmed");
        assertTrue(noConfirmation.body().contains("step_up_required"),
                noConfirmation.body());

        HttpResponse<String> wrongTokenKind = putJson("/api/v1/tenant/sso-policy",
                enabledPolicy, adminToken, adminToken);
        assertEquals(403, wrongTokenKind.statusCode(),
                "an access token must not double as a step-up token");

        HttpResponse<String> enabled = putSsoPolicy(adminToken, enabledPolicy);
        assertEquals(200, enabled.statusCode(), enabled.body());
        assertEquals("AUTO_PROVISION", json.readTree(enabled.body()).get("ssoMode").asText());
        assertEquals(fallbackDomain.toLowerCase(),
                json.readTree(enabled.body()).get("ssoEmailDomain").asText(),
                "the admin API normalizes the configured domain to lowercase");

        HttpResponse<String> blocked = putSsoPolicy(adminToken, Map.of(
                "mode", "LINK_ONLY", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", false));
        assertEquals(400, blocked.statusCode(),
                "a tenant cannot remove its last password login without a linked admin");

        HttpResponse<String> ssoOff = putSsoPolicy(adminToken, Map.of(
                "mode", "DISABLED", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", false));
        assertEquals(400, ssoOff.statusCode(),
                "password login cannot be removed while single sign-on is disabled");

        HttpResponse<String> linked = linkAccount(adminToken, tenant.slug(),
                "guard-admin-subject-" + suffix, adminEmail);
        assertEquals("/security?sso_linked=1", location(linked), location(linked));

        HttpResponse<String> audit = get("/api/v1/audit-events?limit=10", adminToken, Map.of());
        assertEquals(200, audit.statusCode(), audit.body());
        assertTrue(audit.body().contains("auth.oidc.link"),
                "linking an existing account must be audited: " + audit.body());

        // A linked identity is not enough on its own: it must have completed a
        // federated sign-in before local passwords can be removed.
        HttpResponse<String> linkedOnly = putSsoPolicy(adminToken, Map.of(
                "mode", "LINK_ONLY", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", false));
        assertEquals(400, linkedOnly.statusCode(),
                "an identity that has never completed a sign-in must not unlock lockout");

        // The administrator proves the linked identity works before local
        // passwords are removed, so a provider problem cannot lock everyone out.
        Flow probe = begin(tenant.slug());
        assertNotNull(exchange(ssoCode(callback(probe, issue(probe, tenant.slug(),
                "guard-admin-subject-" + suffix, adminEmail, true)))).get("accessToken"),
                "the linked administrator must complete a federated sign-in first");

        HttpResponse<String> lockedDown = putSsoPolicy(adminToken, Map.of(
                "mode", "LINK_ONLY", "defaultRole", "EMPLOYEE",
                "passwordLoginEnabled", false));
        assertEquals(200, lockedDown.statusCode(), lockedDown.body());
        assertFalse(json.readTree(lockedDown.body()).get("passwordLoginEnabled").asBoolean());

        HttpResponse<String> passwordRejected = postJson("/api/v1/auth/login", Map.of(
                "tenantSlug", tenant.slug(), "email", adminEmail, "password", PASSWORD),
                null, Map.of());
        assertEquals(401, passwordRejected.statusCode(),
                "password login must stop once the tenant disables it");

        Flow again = begin(tenant.slug());
        String secondCode = ssoCode(callback(again,
                issue(again, tenant.slug(), "guard-admin-subject-" + suffix, adminEmail, true)));
        assertNotNull(exchange(secondCode).get("accessToken"),
                "the linked administrator can still sign in through the provider");
    }

    private OrganizationApi.TenantView tenant(OrganizationApi.SsoMode mode) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView created = organization.createTenant(
                "sso-" + suffix, "SSO " + suffix, "BUSINESS");
        return organization.setSsoPolicy(created.id(), mode, "EMPLOYEE", true);
    }

    private OrganizationApi.TenantView tenantWithDomain(OrganizationApi.SsoMode mode,
                                                        String domain) {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        OrganizationApi.TenantView created = organization.createTenant(
                "sso-" + suffix, "SSO " + suffix, "BUSINESS");
        return organization.setSsoPolicy(created.id(), mode, "EMPLOYEE", true, domain);
    }

    private Flow begin(String tenantSlug) throws Exception {
        HttpResponse<String> response = get("/api/v1/auth/oidc/start?tenant="
                + URLEncoder.encode(tenantSlug, StandardCharsets.UTF_8), null, Map.of());
        assertEquals(302, response.statusCode(), response.body());
        String location = location(response);
        assertTrue(location.startsWith(IDP.issuer() + "/protocol/openid-connect/auth"),
                "unexpected authorization endpoint: " + location);
        Map<String, String> query = MockOidcServer.parseQuery(URI.create(location).getRawQuery());
        assertEquals("code", query.get("response_type"));
        assertEquals(MockOidcServer.CLIENT_ID, query.get("client_id"));
        assertEquals("S256", query.get("code_challenge_method"));
        assertNotNull(query.get("code_challenge"));
        String browserCookie = setCookie(response, "opspilot_oidc");
        assertNotNull(browserCookie, "the start response must bind the flow to the browser");
        return new Flow(query.get("state"), query.get("nonce"), query.get("code_challenge"),
                browserCookie, null);
    }

    private HttpResponse<String> linkAccount(String bearer, String tenantSlug, String subject,
                                             String email) throws Exception {
        HttpResponse<String> start = postJson("/api/v1/auth/oidc/link/start", Map.of(),
                bearer, Map.of());
        assertEquals(200, start.statusCode(), start.body());
        String authorizationUrl = json.readTree(start.body()).get("authorizationUrl").asText();
        Map<String, String> query =
                MockOidcServer.parseQuery(URI.create(authorizationUrl).getRawQuery());
        String browserCookie = setCookie(start, "opspilot_oidc");
        assertNotNull(browserCookie, "link start must bind the flow to the browser");
        String linkCookie = setCookie(start, "opspilot_oidc_link");
        assertNotNull(linkCookie, "link start must mark the flow as an account link");
        Flow flow = new Flow(query.get("state"), query.get("nonce"), query.get("code_challenge"),
                browserCookie, linkCookie);
        return callback(flow, issue(flow, tenantSlug, subject, email, true));
    }

    private String issue(Flow flow, String tenantSlug, String subject, String email,
                         boolean verified) {
        String code = "code-" + UUID.randomUUID();
        IDP.issue(code, new MockOidcServer.TokenSpec(subject, email, verified, tenantSlug, null,
                flow.nonce(), flow.challenge(), Instant.now().plusSeconds(300), null, false));
        return code;
    }

    private String issueWithoutTenant(Flow flow, String email, boolean verified,
                                      String hostedDomain) {
        String code = "code-" + UUID.randomUUID();
        IDP.issue(code, new MockOidcServer.TokenSpec("subject-" + UUID.randomUUID(), email,
                verified, null, hostedDomain, flow.nonce(), flow.challenge(),
                Instant.now().plusSeconds(300), null, false));
        return code;
    }

    private HttpResponse<String> callback(Flow flow, String code) throws Exception {
        Map<String, String> cookies = new LinkedHashMap<>();
        cookies.put("opspilot_oidc", flow.browserCookie());
        if (flow.linkCookie() != null) {
            cookies.put("opspilot_oidc_link", flow.linkCookie());
        }
        return get("/api/v1/auth/oidc/callback?code="
                        + URLEncoder.encode(code, StandardCharsets.UTF_8) + "&state="
                        + URLEncoder.encode(flow.state(), StandardCharsets.UTF_8),
                null, cookies);
    }

    private String ssoCode(HttpResponse<String> response) {
        return redirectParam(response, "sso_code");
    }

    private String ssoError(HttpResponse<String> response) {
        return redirectParam(response, "sso_error");
    }

    private String redirectParam(HttpResponse<String> response, String name) {
        assertEquals(302, response.statusCode(), response.body());
        String location = location(response);
        URI uri = URI.create(location);
        assertEquals("/login", uri.getPath(), "unexpected redirect: " + location);
        String value = MockOidcServer.parseQuery(uri.getRawQuery()).get(name);
        assertNotNull(value, "expected " + name + " in " + location);
        return value;
    }

    private JsonNode exchange(String code) throws Exception {
        HttpResponse<String> response = postJson("/api/v1/auth/oidc/exchange",
                Map.of("code", code), null, Map.of());
        assertEquals(200, response.statusCode(), response.body());
        assertNotNull(setCookie(response, "opspilot_rt"),
                "a successful exchange must set the refresh cookie");
        assertNotNull(setCookie(response, "opspilot_csrf"),
                "a successful exchange must set a CSRF token");
        JsonNode body = json.readTree(response.body());
        assertFalse(body.get("accessToken").asText().isBlank());
        return body;
    }

    private JsonNode me(String accessToken) throws Exception {
        HttpResponse<String> response = get("/api/v1/auth/me", accessToken, Map.of());
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body());
    }

    /** Completes a federated sign-in so the identity records a last login. */
    private void signIn(String tenantSlug, String subject, String email) throws Exception {
        Flow flow = begin(tenantSlug);
        exchange(ssoCode(callback(flow, issue(flow, tenantSlug, subject, email, true))));
    }

    private String passwordLogin(String tenantSlug, String email) throws Exception {
        HttpResponse<String> response = postJson("/api/v1/auth/login", Map.of(
                "tenantSlug", tenantSlug, "email", email, "password", PASSWORD), null, Map.of());
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body()).get("accessToken").asText();
    }

    private HttpResponse<String> get(String path, String bearer,
                                     Map<String, String> cookies) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path)).GET();
        return send(builder, bearer, cookies);
    }

    private HttpResponse<String> postJson(String path, Object body, String bearer,
                                          Map<String, String> cookies) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                .header("Content-Type", "application/json")
                .POST(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        return send(builder, bearer, cookies);
    }

    private HttpResponse<String> delete(String path, String bearer) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path)).DELETE();
        return send(builder, bearer, Map.of());
    }

    private HttpResponse<String> putJson(String path, Object body, String bearer)
            throws Exception {
        return putJson(path, body, bearer, null);
    }

    private HttpResponse<String> putJson(String path, Object body, String bearer,
                                         String stepUpToken) throws Exception {
        HttpRequest.Builder builder = HttpRequest.newBuilder(URI.create(base() + path))
                .header("Content-Type", "application/json")
                .PUT(HttpRequest.BodyPublishers.ofString(json.writeValueAsString(body)));
        if (stepUpToken != null) {
            builder.header("X-Step-Up-Token", stepUpToken);
        }
        return send(builder, bearer, Map.of());
    }

    private String stepUp(String bearer, String secret) throws Exception {
        HttpResponse<String> response = postJson("/api/v1/auth/step-up",
                Map.of("secret", secret), bearer, Map.of());
        assertEquals(200, response.statusCode(), response.body());
        return json.readTree(response.body()).get("stepUpToken").asText();
    }

    private HttpResponse<String> putSsoPolicy(String bearer, Map<String, Object> body)
            throws Exception {
        return putJson("/api/v1/tenant/sso-policy", body, bearer, stepUp(bearer, PASSWORD));
    }

    private HttpResponse<String> send(HttpRequest.Builder builder, String bearer,
                                      Map<String, String> cookies) throws Exception {
        if (bearer != null) {
            builder.header("Authorization", "Bearer " + bearer);
        }
        if (!cookies.isEmpty()) {
            StringBuilder header = new StringBuilder();
            cookies.forEach((name, value) -> {
                if (!header.isEmpty()) {
                    header.append("; ");
                }
                header.append(name).append('=').append(value);
            });
            builder.header("Cookie", header.toString());
        }
        return HTTP.send(builder.build(), HttpResponse.BodyHandlers.ofString());
    }

    private String base() {
        return "http://localhost:" + port;
    }

    private static String location(HttpResponse<?> response) {
        return response.headers().firstValue("location")
                .orElseThrow(() -> new AssertionError("expected a Location header"));
    }

    private static String setCookie(HttpResponse<?> response, String name) {
        for (String header : response.headers().allValues("set-cookie")) {
            String prefix = name + "=";
            if (!header.startsWith(prefix)) {
                continue;
            }
            int end = header.indexOf(';', prefix.length());
            return end < 0 ? header.substring(prefix.length())
                    : header.substring(prefix.length(), end);
        }
        return null;
    }

    private record Flow(String state, String nonce, String challenge, String browserCookie,
                        String linkCookie) {
    }
}
