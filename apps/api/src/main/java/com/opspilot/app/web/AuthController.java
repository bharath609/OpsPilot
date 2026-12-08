package com.opspilot.app.web;

import com.opspilot.app.security.CsrfTokenService;
import com.opspilot.app.security.OriginGuard;
import com.opspilot.common.security.CurrentUser;
import com.opspilot.common.security.CurrentUserContext;
import com.opspilot.common.tenant.TenantContext;
import com.opspilot.identity.api.AuthService;
import com.opspilot.identity.api.IdentityApi;
import com.opspilot.identity.api.Permissions;
import com.opspilot.organization.api.OrganizationApi;
import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import jakarta.validation.Valid;
import jakarta.validation.constraints.Email;
import jakarta.validation.constraints.NotBlank;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpHeaders;
import org.springframework.http.ResponseCookie;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.CookieValue;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.util.List;
import java.util.Set;
import java.util.UUID;

@RestController
@RequestMapping("/api/v1/auth")
public class AuthController {

    public static final String REFRESH_COOKIE = "opspilot_rt";

    private final AuthService authService;
    private final OrganizationApi organization;
    private final OriginGuard originGuard;
    private final CsrfTokenService csrfTokenService;
    private final boolean cookieSecure;

    public AuthController(AuthService authService, OrganizationApi organization,
                          OriginGuard originGuard, CsrfTokenService csrfTokenService,
                          @Value("${opspilot.auth.cookie-secure:false}") boolean cookieSecure) {
        this.authService = authService;
        this.organization = organization;
        this.originGuard = originGuard;
        this.csrfTokenService = csrfTokenService;
        this.cookieSecure = cookieSecure;
    }

    @PostMapping("/login")
    public ResponseEntity<LoginResponse> login(@Valid @RequestBody LoginRequest request,
                                               HttpServletRequest httpRequest,
                                               HttpServletResponse response) {
        originGuard.check(httpRequest);
        AuthService.LoginResult result = authService.login(request.tenantSlug(), request.email(),
                request.password());
        if (result.mfaRequired() || result.mfaEnrollmentRequired()) {
            clearRefreshCookie(response);
            csrfTokenService.clear(response);
        } else {
            setRefreshCookie(response, result.refreshToken());
            csrfTokenService.issue(response);
        }
        return ResponseEntity.ok(toResponse(result));
    }

    /**
     * Starts forced enrollment for a tenant that requires MFA. The caller holds
     * only the short-lived enrollment challenge, not an access token.
     */
    @PostMapping("/mfa/enroll/start")
    public EnrollmentStartResponse startRequiredEnrollment(
            @Valid @RequestBody MfaTokenRequest request, HttpServletRequest httpRequest) {
        originGuard.check(httpRequest);
        AuthService.MfaEnrollment enrollment =
                authService.beginRequiredEnrollment(request.mfaToken());
        return new EnrollmentStartResponse(enrollment.secret(), enrollment.otpauthUri());
    }

    /** Completes forced enrollment and signs the user in. */
    @PostMapping("/mfa/enroll/complete")
    public ResponseEntity<LoginResponse> completeRequiredEnrollment(
            @Valid @RequestBody EnrollmentCompleteRequest request,
            HttpServletRequest httpRequest, HttpServletResponse response) {
        originGuard.check(httpRequest);
        AuthService.EnrollmentCompleted completed = authService.completeRequiredEnrollment(
                request.mfaToken(), request.code());
        setRefreshCookie(response, completed.login().refreshToken());
        csrfTokenService.issue(response);
        LoginResponse body = toResponse(completed.login());
        return ResponseEntity.ok(new LoginResponse(body.accessToken(), body.expiresIn(),
                body.user(), false, false, null, completed.recoveryCodes()));
    }

    /** Completes the login when the account has a second factor enabled. */
    @PostMapping("/mfa/verify")
    public ResponseEntity<LoginResponse> verifyMfa(@Valid @RequestBody MfaVerifyRequest request,
                                                   HttpServletRequest httpRequest,
                                                   HttpServletResponse response) {
        originGuard.check(httpRequest);
        AuthService.LoginResult result = authService.verifyMfa(request.mfaToken(), request.code());
        setRefreshCookie(response, result.refreshToken());
        csrfTokenService.issue(response);
        return ResponseEntity.ok(toResponse(result));
    }

    @GetMapping("/mfa/status")
    public AuthService.MfaStatus mfaStatus() {
        CurrentUser user = CurrentUserContext.require();
        return authService.mfaStatus(TenantContext.require(), user.id());
    }

    @PostMapping("/mfa/enroll")
    public AuthService.MfaEnrollment enrollMfa() {
        CurrentUser user = CurrentUserContext.require();
        return authService.enrollMfa(TenantContext.require(), user.id());
    }

    @PostMapping("/mfa/activate")
    public RecoveryCodesResponse activateMfa(@Valid @RequestBody MfaCodeRequest request) {
        CurrentUser user = CurrentUserContext.require();
        return new RecoveryCodesResponse(authService.activateMfa(TenantContext.require(),
                user.id(), request.code()));
    }

    @PostMapping("/mfa/disable")
    public ResponseEntity<Void> disableMfa(@Valid @RequestBody MfaDisableRequest request) {
        CurrentUser user = CurrentUserContext.require();
        authService.disableMfa(TenantContext.require(), user.id(), request.password(), request.code());
        return ResponseEntity.noContent().build();
    }

    /** Bootstraps a CSRF token for a browser that already holds a refresh cookie. */
    @GetMapping("/csrf")
    public ResponseEntity<CsrfResponse> csrf(HttpServletResponse response) {
        return ResponseEntity.ok(new CsrfResponse(csrfTokenService.issue(response)));
    }

    @PostMapping("/refresh")
    public ResponseEntity<LoginResponse> refresh(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest request, HttpServletResponse response) {
        originGuard.check(request);
        csrfTokenService.check(request);
        if (refreshToken == null || refreshToken.isBlank()) {
            throw com.opspilot.common.error.ApiException.unauthorized("No refresh token present");
        }
        AuthService.LoginResult result = authService.refresh(refreshToken);
        if (result.mfaRequired() || result.mfaEnrollmentRequired()) {
            clearRefreshCookie(response);
            csrfTokenService.clear(response);
        } else {
            setRefreshCookie(response, result.refreshToken());
            csrfTokenService.issue(response);
        }
        return ResponseEntity.ok(toResponse(result));
    }

    @PostMapping("/logout")
    public ResponseEntity<Void> logout(
            @CookieValue(name = REFRESH_COOKIE, required = false) String refreshToken,
            HttpServletRequest request, HttpServletResponse response) {
        originGuard.check(request);
        csrfTokenService.check(request);
        authService.logout(refreshToken);
        clearRefreshCookie(response);
        csrfTokenService.clear(response);
        return ResponseEntity.noContent().build();
    }

    @GetMapping("/me")
    public ResponseEntity<UserResponse> me() {
        UUID tenantId = TenantContext.require();
        OrganizationApi.TenantView tenant = organization.requireTenant(tenantId);
        com.opspilot.common.security.CurrentUser user =
                com.opspilot.common.security.CurrentUserContext.require();
        return ResponseEntity.ok(new UserResponse(user.id(), tenant.id(), tenant.slug(), tenant.name(),
                user.email(), user.displayName(), user.roles(),
                Permissions.forRoles(user.roles())));
    }

    private LoginResponse toResponse(AuthService.LoginResult result) {
        if (result.mfaEnrollmentRequired()) {
            return new LoginResponse(null, 0, null, false, true, result.mfaToken(), null);
        }
        if (result.mfaRequired()) {
            return new LoginResponse(null, 0, null, true, false, result.mfaToken(), null);
        }
        IdentityApi.UserView user = result.user();
        OrganizationApi.TenantView tenant = organization.requireTenant(user.tenantId());
        return new LoginResponse(result.accessToken(), result.expiresInSeconds(),
                new UserResponse(user.id(), tenant.id(), tenant.slug(), tenant.name(), user.email(),
                        user.displayName(), user.roles(), Permissions.forRoles(user.roles())),
                false, false, null, null);
    }

    private void setRefreshCookie(HttpServletResponse response, String token) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, token)
                .httpOnly(true)
                .secure(cookieSecure)
                .sameSite("Strict")
                .path("/api/v1/auth")
                .maxAge(Duration.ofDays(30))
                .build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    private void clearRefreshCookie(HttpServletResponse response) {
        ResponseCookie cookie = ResponseCookie.from(REFRESH_COOKIE, "")
                .httpOnly(true).secure(cookieSecure).sameSite("Strict")
                .path("/api/v1/auth").maxAge(Duration.ZERO).build();
        response.addHeader(HttpHeaders.SET_COOKIE, cookie.toString());
    }

    public record LoginRequest(@NotBlank String tenantSlug, @NotBlank @Email String email,
                               @NotBlank String password) {
    }

    public record LoginResponse(String accessToken, long expiresIn, UserResponse user,
                                boolean mfaRequired, boolean mfaEnrollmentRequired, String mfaToken,
                                List<String> recoveryCodes) {
    }

    public record EnrollmentStartResponse(String secret, String otpauthUri) {
    }

    public record MfaTokenRequest(@NotBlank String mfaToken) {
    }

    public record EnrollmentCompleteRequest(@NotBlank String mfaToken, @NotBlank String code) {
    }

    public record CsrfResponse(String token) {
    }

    public record MfaVerifyRequest(@NotBlank String mfaToken, @NotBlank String code) {
    }

    public record MfaCodeRequest(@NotBlank String code) {
    }

    public record MfaDisableRequest(@NotBlank String password, @NotBlank String code) {
    }

    public record RecoveryCodesResponse(List<String> recoveryCodes) {
    }

    public record UserResponse(UUID id, UUID tenantId, String tenantSlug, String tenantName,
                               String email, String displayName, Set<String> roles,
                               Set<String> permissions) {
    }
}
