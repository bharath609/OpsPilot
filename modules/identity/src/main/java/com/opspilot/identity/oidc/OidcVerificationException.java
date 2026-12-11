package com.opspilot.identity.oidc;

/**
 * The provider rejected a token or a response. The message is deliberately
 * generic because callers surface it to unauthenticated browsers.
 */
public class OidcVerificationException extends RuntimeException {

    private final String reason;

    public OidcVerificationException(String reason, String message) {
        super(message);
        this.reason = reason;
    }

    public OidcVerificationException(String reason, String message, Throwable cause) {
        super(message, cause);
        this.reason = reason;
    }

    public String getReason() {
        return reason;
    }
}
