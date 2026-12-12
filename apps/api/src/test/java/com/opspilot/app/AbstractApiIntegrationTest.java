package com.opspilot.app;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.ObjectMapper;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.mfa.TotpService;
import com.opspilot.organization.api.OrganizationApi;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.resttestclient.TestRestTemplate;
import org.springframework.http.HttpEntity;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpMethod;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;

import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * End-to-end HTTP tests against the seeded demo tenants. These exercise the
 * security filter chain, tenant isolation, RBAC, SLA clock creation, and the
 * ETag/optimistic-locking contract. Subclasses supply the database.
 */
abstract class AbstractApiIntegrationTest {

    private static final String PASSWORD = "Passw0rd!";

    @Autowired
    private TestRestTemplate rest;

    @Autowired
    private ObjectMapper json;

    @Autowired
    private TotpService totp;

    @Autowired
    private OrganizationApi organization;

    @Autowired
    private IdentityApi identity;

    @Test
    void loginReturnsAccessTokenAndProfile() {
        JsonNode login = login("acme", "admin@acme.test");
        assertFalse(login.get("accessToken").asText().isBlank());
        assertEquals("admin@acme.test", login.at("/user/email").asText());
        assertEquals("acme", login.at("/user/tenantSlug").asText());
        assertTrue(login.at("/user/roles").toString().contains("ADMIN"));

        ResponseEntity<JsonNode> me = get("/api/v1/auth/me", login.get("accessToken").asText());
        assertEquals(HttpStatus.OK, me.getStatusCode());
        assertEquals("Avery Admin", me.getBody().get("displayName").asText());
    }

    @Test
    void invalidCredentialsReturnProblemDetails() {
        ResponseEntity<JsonNode> response = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "admin@acme.test", "password", "wrong-password"));
        assertEquals(HttpStatus.UNAUTHORIZED, response.getStatusCode());
        assertEquals("unauthorized", response.getBody().get("code").asText());
        assertEquals("about:blank", response.getBody().get("type").asText());
        assertNotNull(response.getBody().get("correlationId"));
    }

    @Test
    void employeeCreatesPriorityOneIncidentWithSlaClock() {
        String token = login("acme", "employee@acme.test").get("accessToken").asText();
        ResponseEntity<JsonNode> created = post("/api/v1/incidents", token, null, Map.of(
                "kind", "INCIDENT",
                "summary", "Production checkout latency spike",
                "description", "Checkout requests are timing out for all customers.",
                "impact", "HIGH",
                "urgency", "HIGH"));

        assertEquals(HttpStatus.OK, created.getStatusCode());
        JsonNode ticket = created.getBody();
        assertEquals("P1", ticket.get("priority").asText());
        assertEquals("NEW", ticket.get("status").asText());
        assertEquals(0, ticket.get("version").asLong());
        assertEquals("\"0\"", created.getHeaders().getETag());
        assertNotNull(ticket.get("sla"));
        assertEquals("P1 - Critical", ticket.at("/sla/policyName").asText());
        assertNotNull(ticket.at("/sla/resolutionDueAt").asText());
    }

    @Test
    void assignmentsAndTransitionsHonourEtagVersions() {
        String employeeToken = login("acme", "employee@acme.test").get("accessToken").asText();
        JsonNode agentLogin = login("acme", "agent@acme.test");
        String agentToken = agentLogin.get("accessToken").asText();
        UUID agentId = UUID.fromString(agentLogin.at("/user/id").asText());

        ResponseEntity<JsonNode> created = post("/api/v1/incidents", employeeToken, null, Map.of(
                "kind", "INCIDENT",
                "summary", "VPN keeps dropping during calls",
                "description", "The VPN client reconnects every few minutes.",
                "impact", "HIGH",
                "urgency", "MEDIUM"));
        UUID ticketId = UUID.fromString(created.getBody().get("id").asText());
        assertEquals("\"0\"", created.getHeaders().getETag());

        ResponseEntity<JsonNode> beforeAssignment = get("/api/v1/tickets/" + ticketId, agentToken);
        assertEquals(HttpStatus.OK, beforeAssignment.getStatusCode());
        assertFalse(beforeAssignment.getBody().get("nextStates").toString().contains("IN_PROGRESS"),
                "an unassigned ticket must not advertise IN_PROGRESS");
        assertFalse(beforeAssignment.getBody().get("nextStates").toString().contains("ASSIGNED"));

        ResponseEntity<JsonNode> premature = post("/api/v1/tickets/" + ticketId + "/transitions",
                agentToken, "\"0\"", Map.of("status", "IN_PROGRESS", "note", "too early"));
        assertEquals(HttpStatus.CONFLICT, premature.getStatusCode());
        assertEquals("Assign the ticket before starting work",
                premature.getBody().get("detail").asText());

        Map<String, Object> assignment = new LinkedHashMap<>();
        assignment.put("assigneeId", agentId.toString());
        assignment.put("teamId", null);
        ResponseEntity<JsonNode> assigned = post("/api/v1/tickets/" + ticketId + "/assignments",
                agentToken, "\"0\"", assignment);
        assertEquals(HttpStatus.OK, assigned.getStatusCode());
        assertEquals("ASSIGNED", assigned.getBody().get("status").asText());
        assertEquals(1, assigned.getBody().get("version").asLong());
        assertEquals("\"1\"", assigned.getHeaders().getETag());
        assertTrue(assigned.getBody().get("nextStates").toString().contains("IN_PROGRESS"),
                "an assigned ticket should advertise IN_PROGRESS");

        ResponseEntity<JsonNode> stale = post("/api/v1/tickets/" + ticketId + "/transitions",
                agentToken, "\"0\"", Map.of("status", "IN_PROGRESS", "note", "stale update"));
        assertEquals(HttpStatus.CONFLICT, stale.getStatusCode());
        assertEquals("conflict", stale.getBody().get("code").asText());

        ResponseEntity<JsonNode> progressed = post("/api/v1/tickets/" + ticketId + "/transitions",
                agentToken, "\"1\"", Map.of("status", "IN_PROGRESS", "note", "started work"));
        assertEquals(HttpStatus.OK, progressed.getStatusCode());
        assertEquals("IN_PROGRESS", progressed.getBody().get("status").asText());
        assertEquals(2, progressed.getBody().get("version").asLong());

        ResponseEntity<JsonNode> resolved = post("/api/v1/tickets/" + ticketId + "/resolve",
                agentToken, "\"2\"", Map.of("note", "Client upgraded"));
        assertEquals(HttpStatus.OK, resolved.getStatusCode());
        assertEquals("RESOLVED", resolved.getBody().get("status").asText());
        assertEquals("MET", resolved.getBody().at("/sla/status").asText());
        assertEquals("MET", resolved.getBody().at("/sla/resolutionState").asText());
    }

    @Test
    void tenantIsolationHidesCrossTenantTickets() {
        String acmeAdmin = login("acme", "admin@acme.test").get("accessToken").asText();
        String globexEmployee = login("globex", "employee@globex.test").get("accessToken").asText();
        String globexAdmin = login("globex", "admin@globex.test").get("accessToken").asText();

        ResponseEntity<JsonNode> acmeTickets = get("/api/v1/tickets?limit=1", acmeAdmin);
        UUID acmeTicketId = UUID.fromString(acmeTickets.getBody().at("/items/0/id").asText());

        ResponseEntity<JsonNode> crossTenant = get("/api/v1/tickets/" + acmeTicketId, globexEmployee);
        assertEquals(HttpStatus.NOT_FOUND, crossTenant.getStatusCode());
        assertEquals("not_found", crossTenant.getBody().get("code").asText());

        ResponseEntity<JsonNode> globexTickets = get("/api/v1/tickets?limit=1", globexAdmin);
        UUID globexTicketId = UUID.fromString(globexTickets.getBody().at("/items/0/id").asText());
        ResponseEntity<JsonNode> reverse = get("/api/v1/tickets/" + globexTicketId, acmeAdmin);
        assertEquals(HttpStatus.NOT_FOUND, reverse.getStatusCode());
    }

    @Test
    void employeeListIsScopedToOwnRequests() {
        JsonNode login = login("acme", "employee@acme.test");
        String token = login.get("accessToken").asText();
        String employeeId = login.at("/user/id").asText();

        ResponseEntity<JsonNode> response = get("/api/v1/tickets?limit=50", token);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        JsonNode items = response.getBody().get("items");
        assertTrue(items.size() > 0);
        for (JsonNode item : items) {
            assertEquals(employeeId, item.get("requesterId").asText(),
                    "employees must only see their own tickets");
        }
    }

    @Test
    void catalogWritesRequireCatalogueManagement() {
        String token = login("acme", "employee@acme.test").get("accessToken").asText();
        ResponseEntity<JsonNode> read = get("/api/v1/request-catalog", token);
        assertEquals(HttpStatus.OK, read.getStatusCode());
        assertTrue(read.getBody().size() >= 5);

        ResponseEntity<JsonNode> forbidden = post("/api/v1/request-catalog", token, null, Map.of(
                "code", "UNAUTHORISED",
                "name", "Should not be created",
                "description", "Employees cannot manage the catalogue.",
                "category", "Test"));
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode());
    }

    @Test
    void repeatedFailedLoginsLockTheAccount() {
        for (int attempt = 1; attempt <= 5; attempt++) {
            ResponseEntity<JsonNode> failed = post("/api/v1/auth/login", null, null,
                    Map.of("tenantSlug", "acme", "email", "approver@acme.test",
                            "password", "wrong-password-" + attempt));
            assertEquals(HttpStatus.UNAUTHORIZED, failed.getStatusCode());
        }
        ResponseEntity<JsonNode> locked = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "approver@acme.test", "password", PASSWORD));
        assertEquals(HttpStatus.UNAUTHORIZED, locked.getStatusCode());
        assertEquals("unauthorized", locked.getBody().get("code").asText());
    }

    @Test
    void refreshTokenReuseRevokesTheTokenFamily() {
        ResponseEntity<JsonNode> login = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "employee2@acme.test", "password", PASSWORD));
        assertEquals(HttpStatus.OK, login.getStatusCode());
        String first = cookie(login, "opspilot_rt");
        String firstCsrf = cookie(login, "opspilot_csrf");

        ResponseEntity<JsonNode> rotated = postWithCookie("/api/v1/auth/refresh", first, firstCsrf);
        assertEquals(HttpStatus.OK, rotated.getStatusCode());
        String second = cookie(rotated, "opspilot_rt");
        String secondCsrf = cookie(rotated, "opspilot_csrf");
        assertNotEquals(first, second);
        assertNotEquals(firstCsrf, secondCsrf);

        ResponseEntity<JsonNode> replay = postWithCookie("/api/v1/auth/refresh", first, firstCsrf);
        assertEquals(HttpStatus.UNAUTHORIZED, replay.getStatusCode());

        ResponseEntity<JsonNode> afterReuse = postWithCookie("/api/v1/auth/refresh", second, secondCsrf);
        assertEquals(HttpStatus.UNAUTHORIZED, afterReuse.getStatusCode(),
                "replay detection must revoke the rotated token too");
    }

    @Test
    void refreshWithoutCsrfTokenIsRejected() {
        ResponseEntity<JsonNode> login = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "employee2@acme.test", "password", PASSWORD));
        assertEquals(HttpStatus.OK, login.getStatusCode());
        String refresh = cookie(login, "opspilot_rt");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.COOKIE, "opspilot_rt=" + refresh);
        ResponseEntity<String> response = rest.exchange("/api/v1/auth/refresh", HttpMethod.POST,
                new HttpEntity<>("{}", headers), String.class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode(),
                "refresh must require a matching CSRF token");

        HttpHeaders wrong = new HttpHeaders();
        wrong.setContentType(MediaType.APPLICATION_JSON);
        wrong.set(HttpHeaders.COOKIE, "opspilot_rt=" + refresh + "; opspilot_csrf=wrong");
        wrong.set("X-CSRF-Token", "also-wrong");
        ResponseEntity<String> mismatched = rest.exchange("/api/v1/auth/refresh", HttpMethod.POST,
                new HttpEntity<>("{}", wrong), String.class);
        assertEquals(HttpStatus.FORBIDDEN, mismatched.getStatusCode());
    }

    @Test
    void securityHeadersAreSetOnTheSpa() {
        ResponseEntity<String> response = rest.getForEntity("/", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        HttpHeaders headers = response.getHeaders();
        assertEquals("DENY", headers.getFirst("X-Frame-Options"));
        assertEquals("no-referrer", headers.getFirst("Referrer-Policy"));
        assertNotNull(headers.getFirst("Content-Security-Policy"));
        assertTrue(headers.getFirst("Content-Security-Policy").contains("frame-ancestors 'none'"));
        assertNotNull(headers.getFirst("Permissions-Policy"));
    }

    @Test
    void prometheusExposesBusinessMetrics() {
        ResponseEntity<String> response = rest.getForEntity("/actuator/prometheus", String.class);
        assertEquals(HttpStatus.OK, response.getStatusCode());
        String body = response.getBody();
        assertNotNull(body);
        assertTrue(body.contains("opspilot_outbox_pending"),
                "outbox backlog metric must be exported");
        assertTrue(body.contains("opspilot_sla_clocks"),
                "SLA clock state metrics must be exported");
        assertTrue(body.contains("http_server_requests"),
                "HTTP server metrics must be exported");
    }

    @Test
    void refreshRejectsAnUntrustedOrigin() {
        ResponseEntity<JsonNode> login = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "employee2@acme.test", "password", PASSWORD));
        assertEquals(HttpStatus.OK, login.getStatusCode());
        String refresh = cookie(login, "opspilot_rt");
        String csrf = cookie(login, "opspilot_csrf");

        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.COOKIE, "opspilot_rt=" + refresh + "; opspilot_csrf=" + csrf);
        headers.set("X-CSRF-Token", csrf);
        headers.set(HttpHeaders.ORIGIN, "https://attacker.example");
        ResponseEntity<String> response = rest.exchange("/api/v1/auth/refresh", HttpMethod.POST,
                new HttpEntity<>("{}", headers), String.class);

        assertEquals(HttpStatus.FORBIDDEN, response.getStatusCode(),
                "CORS/origin guard must reject a cross-site refresh");
    }

    @Test
    void mfaEnrollmentRequiresASecondFactor() {
        JsonNode initial = login("acme", "agent2@acme.test");
        String token = initial.get("accessToken").asText();

        ResponseEntity<JsonNode> enrolled = post("/api/v1/auth/mfa/enroll", token, null, Map.of());
        assertEquals(HttpStatus.OK, enrolled.getStatusCode());
        String secret = enrolled.getBody().get("secret").asText();
        assertFalse(secret.isBlank());
        assertTrue(enrolled.getBody().get("otpauthUri").asText().startsWith("otpauth://totp/"));

        ResponseEntity<JsonNode> activated = post("/api/v1/auth/mfa/activate", token, null,
                Map.of("code", totp.generateCode(secret, Instant.now())));
        assertEquals(HttpStatus.OK, activated.getStatusCode());
        assertEquals(10, activated.getBody().get("recoveryCodes").size());

        ResponseEntity<JsonNode> challenged = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", "acme", "email", "agent2@acme.test", "password", PASSWORD));
        assertEquals(HttpStatus.OK, challenged.getStatusCode());
        assertTrue(challenged.getBody().get("mfaRequired").asBoolean());
        assertNotNull(challenged.getBody().get("mfaToken"));
        JsonNode mfaAccessToken = challenged.getBody().get("accessToken");
        assertTrue(mfaAccessToken == null || mfaAccessToken.isNull(),
                "tokens must not be issued before the second factor");

        String mfaToken = challenged.getBody().get("mfaToken").asText();
        ResponseEntity<JsonNode> wrong = post("/api/v1/auth/mfa/verify", null, null,
                Map.of("mfaToken", mfaToken, "code", "000000"));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatusCode());

        ResponseEntity<JsonNode> verified = post("/api/v1/auth/mfa/verify", null, null,
                Map.of("mfaToken", mfaToken,
                        "code", totp.generateCode(secret, Instant.now())));
        assertEquals(HttpStatus.OK, verified.getStatusCode());
        assertFalse(verified.getBody().get("accessToken").asText().isBlank());
        String accessToken = verified.getBody().get("accessToken").asText();
        assertEquals(HttpStatus.OK, get("/api/v1/auth/me", accessToken).getStatusCode());

        ResponseEntity<JsonNode> disabled = post("/api/v1/auth/mfa/disable", accessToken, null,
                Map.of("password", PASSWORD, "code", totp.generateCode(secret, Instant.now())));
        assertEquals(HttpStatus.NO_CONTENT, disabled.getStatusCode());

        JsonNode afterDisable = login("acme", "agent2@acme.test");
        JsonNode mfaRequiredAfterDisable = afterDisable.get("mfaRequired");
        assertTrue(mfaRequiredAfterDisable == null || !mfaRequiredAfterDisable.asBoolean());
        assertFalse(afterDisable.get("accessToken").asText().isBlank());
    }

    @Test
    void adminCanResetAnotherUsersMfaAndTheResetIsAudited() {
        JsonNode targetSession = login("acme", "agent2@acme.test");
        String targetToken = targetSession.get("accessToken").asText();
        ResponseEntity<JsonNode> enrolled = post("/api/v1/auth/mfa/enroll", targetToken, null, Map.of());
        String secret = enrolled.getBody().get("secret").asText();
        ResponseEntity<JsonNode> activated = post("/api/v1/auth/mfa/activate", targetToken, null,
                Map.of("code", totp.generateCode(secret, Instant.now())));
        assertEquals(HttpStatus.OK, activated.getStatusCode());

        JsonNode adminSession = login("acme", "admin@acme.test");
        String adminToken = adminSession.get("accessToken").asText();
        ResponseEntity<JsonNode> users = get("/api/v1/users", adminToken);
        String targetId = null;
        for (JsonNode candidate : users.getBody()) {
            if ("agent2@acme.test".equals(candidate.get("email").asText())) {
                targetId = candidate.get("id").asText();
                assertTrue(candidate.get("mfaEnabled").asBoolean());
            }
        }
        assertNotNull(targetId, "agent2 must be listed for the tenant admin");

        ResponseEntity<JsonNode> forbidden = post("/api/v1/users/" + targetId + "/mfa/reset",
                login("acme", "agent@acme.test").get("accessToken").asText(), null, Map.of());
        assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode(),
                "non-admins must not reset another user's second factor");

        ResponseEntity<JsonNode> unconfirmed = post("/api/v1/users/" + targetId + "/mfa/reset",
                adminToken, null, Map.of());
        assertEquals(HttpStatus.FORBIDDEN, unconfirmed.getStatusCode(),
                "an administrator must confirm the reset before it happens");
        assertEquals("step_up_required", unconfirmed.getBody().get("code").asText());

        ResponseEntity<JsonNode> reset = postWithStepUp("/api/v1/users/" + targetId + "/mfa/reset",
                adminToken, null, Map.of(), stepUp(adminToken, PASSWORD));
        assertEquals(HttpStatus.NO_CONTENT, reset.getStatusCode());

        JsonNode afterReset = login("acme", "agent2@acme.test");
        JsonNode mfaRequired = afterReset.get("mfaRequired");
        assertTrue(mfaRequired == null || !mfaRequired.asBoolean(),
                "MFA must be disabled after an administrative reset");
        assertFalse(afterReset.get("accessToken").asText().isBlank());

        ResponseEntity<JsonNode> audit = get("/api/v1/audit-events?limit=5", adminToken);
        assertEquals(HttpStatus.OK, audit.getStatusCode());
        JsonNode newest = audit.getBody().get("items").get(0);
        assertEquals("user.mfa.reset", newest.get("action").asText());
        assertEquals(targetId, newest.get("entityId").asText());
    }

    @Test
    void stepUpConfirmsTheAccountAndCannotBeUsedAsAnAccessToken() {
        String adminToken = login("acme", "admin@acme.test").get("accessToken").asText();

        ResponseEntity<JsonNode> wrong = post("/api/v1/auth/step-up", adminToken, null,
                Map.of("secret", "wrong-password"));
        assertEquals(HttpStatus.UNAUTHORIZED, wrong.getStatusCode());

        ResponseEntity<JsonNode> granted = post("/api/v1/auth/step-up", adminToken, null,
                Map.of("secret", PASSWORD));
        assertEquals(HttpStatus.OK, granted.getStatusCode(), granted.getBody().toString());
        String stepUpToken = granted.getBody().get("stepUpToken").asText();
        assertFalse(stepUpToken.isBlank());
        assertTrue(granted.getBody().get("expiresInSeconds").asLong() > 0);

        assertEquals(HttpStatus.UNAUTHORIZED, get("/api/v1/auth/me", stepUpToken).getStatusCode(),
                "a step-up token must not authenticate a request");

        ResponseEntity<JsonNode> accessTokenAsConfirmation = put("/api/v1/tenant/sso-policy",
                adminToken,
                Map.of("mode", "DISABLED", "defaultRole", "EMPLOYEE",
                        "passwordLoginEnabled", true),
                adminToken);
        assertEquals(HttpStatus.FORBIDDEN, accessTokenAsConfirmation.getStatusCode(),
                "an access token must not stand in for a step-up token");
    }

    @Test
    void tenantMfaPolicyForcesEnrollmentForAccountsWithoutASecondFactor() {
        String suffix = UUID.randomUUID().toString().substring(0, 8);
        String slug = "policy-" + suffix;
        String adminEmail = "policy-admin-" + suffix + "@example.test";
        String employeeEmail = "policy-employee-" + suffix + "@example.test";
        OrganizationApi.TenantView tenant = organization.createTenant(slug,
                "MFA Policy " + suffix, "BUSINESS");
        identity.createUser(tenant.id(), adminEmail, "Policy Admin", PASSWORD, Set.of("ADMIN"));
        identity.createUser(tenant.id(), employeeEmail, "Policy Employee", PASSWORD, Set.of("EMPLOYEE"));

        String adminToken = login(slug, adminEmail).get("accessToken").asText();
        ResponseEntity<JsonNode> blocked = put("/api/v1/tenant/mfa-policy", adminToken,
                Map.of("requireMfa", true), stepUp(adminToken, PASSWORD));
        assertEquals(HttpStatus.BAD_REQUEST, blocked.getStatusCode(),
                "an administrator without MFA must not be able to require it for the tenant");

        ResponseEntity<JsonNode> enrollment = post("/api/v1/auth/mfa/enroll", adminToken, null,
                Map.of());
        String adminSecret = enrollment.getBody().get("secret").asText();
        ResponseEntity<JsonNode> activated = post("/api/v1/auth/mfa/activate", adminToken, null,
                Map.of("code", totp.generateCode(adminSecret, Instant.now())));
        assertEquals(HttpStatus.OK, activated.getStatusCode());

        ResponseEntity<JsonNode> policy = put("/api/v1/tenant/mfa-policy", adminToken,
                Map.of("requireMfa", true),
                stepUp(adminToken, totp.generateCode(adminSecret, Instant.now())));
        try {
            assertEquals(HttpStatus.OK, policy.getStatusCode());
            assertTrue(policy.getBody().get("requireMfa").asBoolean());

            ResponseEntity<JsonNode> blockedDisable = post("/api/v1/auth/mfa/disable",
                    adminToken, null, Map.of("password", PASSWORD,
                            "code", totp.generateCode(adminSecret, Instant.now())));
            assertEquals(HttpStatus.BAD_REQUEST, blockedDisable.getStatusCode(),
                    "user-level MFA cannot be disabled while the tenant requires it");

            ResponseEntity<JsonNode> forced = post("/api/v1/auth/login", null, null,
                    Map.of("tenantSlug", slug, "email", employeeEmail, "password", PASSWORD));
            assertEquals(HttpStatus.OK, forced.getStatusCode());
            assertTrue(forced.getBody().get("mfaEnrollmentRequired").asBoolean());
            assertNotNull(forced.getBody().get("mfaToken"));
            JsonNode earlyToken = forced.getBody().get("accessToken");
            assertTrue(earlyToken == null || earlyToken.isNull(),
                    "a tenant policy must not issue tokens before enrollment");

            String enrollmentToken = forced.getBody().get("mfaToken").asText();
            ResponseEntity<JsonNode> started = post("/api/v1/auth/mfa/enroll/start", null, null,
                    Map.of("mfaToken", enrollmentToken));
            assertEquals(HttpStatus.OK, started.getStatusCode());
            String employeeSecret = started.getBody().get("secret").asText();
            assertFalse(employeeSecret.isBlank());

            ResponseEntity<JsonNode> completed = post("/api/v1/auth/mfa/enroll/complete", null,
                    null, Map.of("mfaToken", enrollmentToken,
                            "code", totp.generateCode(employeeSecret, Instant.now())));
            assertEquals(HttpStatus.OK, completed.getStatusCode());
            assertFalse(completed.getBody().get("accessToken").asText().isBlank());
            assertEquals(10, completed.getBody().get("recoveryCodes").size());
            assertFalse(completed.getBody().get("mfaEnrollmentRequired").asBoolean());
            String employeeToken = completed.getBody().get("accessToken").asText();
            assertEquals(HttpStatus.OK, get("/api/v1/auth/me", employeeToken).getStatusCode());

            ResponseEntity<JsonNode> forbidden = put("/api/v1/tenant/mfa-policy", employeeToken,
                    Map.of("requireMfa", false));
            assertEquals(HttpStatus.FORBIDDEN, forbidden.getStatusCode(),
                    "only tenant administrators may change the MFA policy");

            ResponseEntity<JsonNode> nextLogin = post("/api/v1/auth/login", null, null,
                    Map.of("tenantSlug", slug, "email", employeeEmail, "password", PASSWORD));
            assertEquals(HttpStatus.OK, nextLogin.getStatusCode());
            assertTrue(nextLogin.getBody().get("mfaRequired").asBoolean());
            assertNotNull(nextLogin.getBody().get("mfaToken"));
        } finally {
            put("/api/v1/tenant/mfa-policy", adminToken, Map.of("requireMfa", false),
                    stepUp(adminToken, totp.generateCode(adminSecret, Instant.now())));
        }
    }

    private String cookie(ResponseEntity<?> response, String name) {
        List<String> setCookies = response.getHeaders().get(HttpHeaders.SET_COOKIE);
        assertNotNull(setCookies, "expected a Set-Cookie header");
        String prefix = name + "=";
        for (String setCookie : setCookies) {
            int start = setCookie.indexOf(prefix);
            if (start < 0) {
                continue;
            }
            int end = setCookie.indexOf(';', start);
            return end < 0
                    ? setCookie.substring(start + prefix.length())
                    : setCookie.substring(start + prefix.length(), end);
        }
        throw new AssertionError("expected " + name + " cookie in " + setCookies);
    }

    private ResponseEntity<JsonNode> postWithCookie(String path, String refreshToken, String csrfToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.set(HttpHeaders.COOKIE,
                "opspilot_rt=" + refreshToken + "; opspilot_csrf=" + csrfToken);
        headers.set("X-CSRF-Token", csrfToken);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>("{}", headers), JsonNode.class);
    }

    private JsonNode login(String tenantSlug, String email) {
        ResponseEntity<JsonNode> response = post("/api/v1/auth/login", null, null,
                Map.of("tenantSlug", tenantSlug, "email", email, "password", PASSWORD));
        assertEquals(HttpStatus.OK, response.getStatusCode(),
                () -> "login failed for " + email + ": " + response.getBody());
        return response.getBody();
    }

    private ResponseEntity<JsonNode> get(String path, String token) {
        HttpHeaders headers = new HttpHeaders();
        headers.setBearerAuth(token);
        return rest.exchange(path, HttpMethod.GET, new HttpEntity<>(headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> post(String path, String token, String ifMatch, Object body) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        if (token != null) {
            headers.setBearerAuth(token);
        }
        if (ifMatch != null) {
            headers.set(HttpHeaders.IF_MATCH, ifMatch);
        }
        String payload = json.writeValueAsString(body);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> put(String path, String token, Object body) {
        return put(path, token, body, null);
    }

    private ResponseEntity<JsonNode> put(String path, String token, Object body,
                                         String stepUpToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        if (stepUpToken != null) {
            headers.set("X-Step-Up-Token", stepUpToken);
        }
        String payload = json.writeValueAsString(body);
        return rest.exchange(path, HttpMethod.PUT, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private ResponseEntity<JsonNode> postWithStepUp(String path, String token, String ifMatch,
                                                    Object body, String stepUpToken) {
        HttpHeaders headers = new HttpHeaders();
        headers.setContentType(MediaType.APPLICATION_JSON);
        headers.setBearerAuth(token);
        headers.set("X-Step-Up-Token", stepUpToken);
        if (ifMatch != null) {
            headers.set(HttpHeaders.IF_MATCH, ifMatch);
        }
        String payload = json.writeValueAsString(body);
        return rest.exchange(path, HttpMethod.POST, new HttpEntity<>(payload, headers), JsonNode.class);
    }

    private String stepUp(String token, String secret) {
        ResponseEntity<JsonNode> response = post("/api/v1/auth/step-up", token, null,
                Map.of("secret", secret));
        assertEquals(HttpStatus.OK, response.getStatusCode(), () -> "step-up failed: " + response.getBody());
        return response.getBody().get("stepUpToken").asText();
    }
}
