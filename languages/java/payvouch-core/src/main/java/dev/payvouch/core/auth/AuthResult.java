package dev.payvouch.core.auth;

/** Authentication result as evidence. */
public record AuthResult(boolean success, String method, String evidenceRef, String failureReason) {

    public static AuthResult ok(String method, String evidenceRef) {
        return new AuthResult(true, method, evidenceRef, null);
    }

    public static AuthResult fail(String method, String failureReason) {
        return new AuthResult(false, method, null, failureReason);
    }
}
