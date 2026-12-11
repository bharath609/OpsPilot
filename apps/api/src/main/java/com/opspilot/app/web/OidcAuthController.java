package com.opspilot.app.web;

import com.opspilot.app.security.CsrfTokenService;
import com.opspilot.app.security.OriginGuard;
import com.opspilot.app.security.SessionCookies;
import com.opspilot.common.error.ApiException;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.identity.api.AuthService;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.api.OidcApi;
import com.opspilot.identity.api.OidcLoginService;
import com.opspilot.identity.api.Permissions;
import com.opspilot.identity.oidc.OidcProperties;
import com.opspilot.organization.api.OrganizationApi;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.NotBlank;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.DeleteMapping;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.util.UriComponentsBuilder;

import java.net.URI;
import java.time.Duration;

/**
 * Browser-facing half of OIDC federation: redirect the user to the provider,
 * receive the callback, and let the SPA exchange a single-use code for an
 * OpsPilot session. Tokens never appear in a URL.
 */
@RestController
@RequestMapping("/api/v1/auth/oidc")
public class OidcAuthController {

    private static final Logger log = LoggerFactory.getLogger(OidcAuthController.class);

    /** Browser binding for one authorization request. */
    static final String STATE_COOKIE = "opspilot_oidc";
    /** Present only for account-linking requests, so errors return to the security page. */
    static final String LINK_COOKIE = "opspilot_oidc_link";
    private static final String STATE_PATH = "/api/v1/auth/oidc";

    private final OidcApi oidc;
    private final OidcProperties properties;
    private final OrganizationApi organization;
    private final OriginGuard originGuard;
    private final CsrfTokenService csrfTokenService;
    private final SessionCookies cookies;
    private final boolean cookieSecure;

    public OidcAuthController(OidcApi oidc, OidcProperties properties,
                              OrganizationApi organization, OriginGuard originGuard,
                              CsrfTokenService csrfTokenService, SessionCookies cookies,
                              @Value("${opspilot.auth.cookie-secure:false}") boolean cookieSecure) {
        this.oidc = oidc;
        this.properties = properties;
        this.organization = organization;
        this.originGuard = originGuard;
        this.csrfTokenService = csrfTokenService;
        this.cookies = cookies;
        this.cookieSecure = cookieSecure;
    }

    @GetMapping("/config")
    public ConfigResponse config() {
        boolean enabled = oidc.enabled();
        return new ConfigResponse(enabled, enabled ? properties.getProviderName() : null);
    }

    @GetMapping("/start")
    public ResponseEntity<Void> start(@RequestParam("tenant") String tenant,
                                      HttpServletResponse response) {
        OidcApi.Start started = oidc.start(tenant);
        setStateCookie(response, started.browserToken(), started.stateTtl());
        return ResponseEntity.status(HttpStatus.FOUND)
                .location(URI.create(started.authorizationUrl()))
                .build();
    }

    /**
     * Links the provider identity to the signed-in account. The SPA calls this
     * with its access token, then navigates to the returned provider URL; the
     * callback attaches the identity to this user rather than resolving an
     * account from the email claim.
     */
    @PostMapping("/link/start")
    public ResponseEntity<LinkStartResponse> startLink(HttpServletRequest httpRequest,
                                                       HttpServletResponse response) {
        originGuard.check(httpRequest);
        CurrentUser caller = CurrentUserContext.require();
        OidcApi.Start started = oidc.startLink(caller.id());
        setStateCookie(response, started.browserToken(), started.stateTtl());
        setLinkCookie(response, started.stateTtl());
        return ResponseEntity.ok(new LinkStartResponse(started.authorizationUrl()));
    }

    /** Federated identities currently attached to the signed-in account. */
    @GetMapping("/link")
    public java.util.List<OidcApi.LinkedIdentity> links() {
        return oidc.linkedIdentities(CurrentUserContext.require().id());
    }

    /**
     * Detaches the signed-in account from the provider. Existing sessions stay
     * valid; the account falls back to its password and any other factors.
     */
    @DeleteMapping("/link")
    public ResponseEntity<Void> unlink(HttpServletRequest httpRequest) {
        originGuard.check(httpRequest);
        oidc.unlink(CurrentUserContext.require().id());
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/callback")
    public ResponseEntity<Void> callback(
            @RequestParam(name = "code", required = false) String code,
            @RequestParam(name = "state", required = false) String state,
            @RequestParam(name = "error", required = false) String providerError,
            @CookieValue(name = STATE_COOKIE, required = false) String browserToken,
            @CookieValue(name = LINK_COOKIE, required = false) String linkCookie,
            HttpServletResponse response) {
        clearStateCookie(response);
        clearLinkCookie(response);
        boolean linkFlow = "1".equals(linkCookie);
        String target = linkFlow ? properties.getPostLinkRedirect()
                : properties.getPostLoginRedirect();
        if (providerError != null && !providerError.isBlank()) {
            return redirectWithParam(target, true, "provider_rejected");
        }
        try {
            OidcApi.Callback completed = oidc.complete(state, code, browserToken);
            if (completed.linked()) {
                return redirectLinked();
            }
            return redirectWithParam(target, false, completed.exchangeCode());
        } catch (OidcLoginService.OidcFlowException ex) {
            log.info("OIDC sign-in rejected: {} ({})", ex.getReason(), ex.getMessage());
            return redirectWithParam(target, true, ex.getReason());
        } catch (ApiException ex) {
            return redirectWithParam(target, true, ex.code());
        } catch (RuntimeException ex) {
            log.warn("OIDC callback failed unexpectedly: {}", ex.getMessage());
            return redirectWithParam(target, true, "sign_in_failed");
        }
    }

    @PostMapping("/exchange")
    public ResponseEntity<AuthController.LoginResponse> exchange(
            @Valid @RequestBody ExchangeRequest request, HttpServletRequest httpRequest,
            HttpServletResponse response) {
        originGuard.check(httpRequest);
        AuthService.LoginResult result = oidc.exchange(request.code());
        cookies.setRefresh(response, result.refreshToken());
        csrfTokenService.issue(response);
        IdentityApi.UserView user = result.user();
        OrganizationApi.TenantView tenant = organization.requireTenant(user.tenantId());
        AuthController.UserResponse body = new AuthController.UserResponse(user.id(), tenant.id(),
                tenant.slug(), tenant.name(), user.email(), user.displayName(), user.roles(),
                Permissions.forRoles(user.roles()));
        return ResponseEntity.ok(new AuthController.LoginResponse(result.accessToken(),
                result.expiresInSeconds(), body, false, false, null, null));
    }

    private ResponseEntity<Void> redirectWithParam(String target, boolean error, String value) {
        String path = safeTarget(target);
        URI location = UriComponentsBuilder.fromPath(path)
                .queryParam(error ? "sso_error" : "sso_code", value)
                .build()
                .encode()
                .toUri();
        return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
    }

    private ResponseEntity<Void> redirectLinked() {
        URI location = UriComponentsBuilder.fromPath(safeTarget(properties.getPostLinkRedirect()))
                .queryParam("sso_linked", "1")
                .build()
                .encode()
                .toUri();
        return ResponseEntity.status(HttpStatus.FOUND).location(location).build();
    }

    private String safeTarget(String target) {
        if (target == null || !target.startsWith("/") || target.startsWith("//")) {
            return "/login";
        }
        return target;
    }

    private void setStateCookie(HttpServletResponse response, String token, Duration ttl) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(STATE_COOKIE, token)
                .httpOnly(true).secure(cookieSecure).sameSite("Lax")
                .path(STATE_PATH).maxAge(ttl).build().toString());
    }

    private void clearStateCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(STATE_COOKIE, "")
                .httpOnly(true).secure(cookieSecure).sameSite("Lax")
                .path(STATE_PATH).maxAge(Duration.ZERO).build().toString());
    }

    private void setLinkCookie(HttpServletResponse response, Duration ttl) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(LINK_COOKIE, "1")
                .httpOnly(true).secure(cookieSecure).sameSite("Lax")
                .path(STATE_PATH).maxAge(ttl).build().toString());
    }

    private void clearLinkCookie(HttpServletResponse response) {
        response.addHeader(HttpHeaders.SET_COOKIE, ResponseCookie.from(LINK_COOKIE, "")
                .httpOnly(true).secure(cookieSecure).sameSite("Lax")
                .path(STATE_PATH).maxAge(Duration.ZERO).build().toString());
    }

    public record ConfigResponse(boolean enabled, String providerName) {
    }

    public record ExchangeRequest(@NotBlank String code) {
    }

    public record LinkStartResponse(String authorizationUrl) {
    }
}
