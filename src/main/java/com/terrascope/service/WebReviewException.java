package com.terrascope.service;

/**
 * A web review could not start or run. The kind lets the UI react: {@link Kind#NOT_ACKNOWLEDGED}
 * and {@link Kind#CONFIRM_NON_LOCAL} are gates the user must pass, not faults.
 */
public class WebReviewException extends TerraScopeException {

    public enum Kind {
        /** The authorised-use notice has not been acknowledged for this account. */
        NOT_ACKNOWLEDGED,
        /** A non-local origin is targeted and the user has not confirmed it this time. */
        CONFIRM_NON_LOCAL,
        /** The proxy or a spider is already running; only one of each runs at a time. */
        ALREADY_RUNNING,
        /** The proxy could not open its listen socket or build its CA. */
        PROXY_FAILED,
        /** The requested URL is outside the session scope and was refused. */
        OUT_OF_SCOPE,
        /** The engine failed for another reason. */
        ENGINE_FAILED
    }

    private final Kind kind;

    public WebReviewException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public WebReviewException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
