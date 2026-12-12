package com.opspilot.app.security;

import com.opspilot.common.error.ApiException;
import com.opspilot.common.security.CurrentUser;
import io.jsonwebtoken.JwtException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;

import java.util.Map;

/**
 * Requires a recent credential confirmation for sensitive actions. The
 * confirmation is minted by {@code POST /api/v1/auth/step-up} and is bound to
 * the signed-in user and tenant. A step-up token is deliberately not an access
 * token: it carries no roles and cannot authenticate a request.
 */
@Component
public class StepUpGuard {

    private final JwtService jwtService;

    public StepUpGuard(JwtService jwtService) {
        this.jwtService = jwtService;
    }

    public void require(CurrentUser user, String stepUpToken) {
        if (stepUpToken == null || stepUpToken.isBlank()) {
            throw required("Confirm your password or authenticator code to continue");
        }
        try {
            JwtService.StepUpPrincipal principal = jwtService.parseStepUp(stepUpToken);
            if (!principal.userId().equals(user.id())
                    || !principal.tenantId().equals(user.tenantId())) {
                throw required("This confirmation belongs to another account");
            }
        } catch (JwtException | IllegalArgumentException ex) {
            throw required("Your confirmation expired. Confirm again.");
        }
    }

    private ApiException required(String detail) {
        return new ApiException(HttpStatus.FORBIDDEN, "step_up_required", detail, Map.of());
    }
}
