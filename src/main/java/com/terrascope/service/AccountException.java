package com.terrascope.service;

import java.time.Duration;

public class AccountException extends TerraScopeException {

    public enum Kind {
        INVALID_USERNAME, USERNAME_TAKEN, WEAK_PASSWORD, WRONG_CREDENTIALS, LOCKED_OUT, NOT_SIGNED_IN, STORAGE
    }

    private final Kind kind;
    private final Duration retryAfter;

    public AccountException(Kind kind, String message, String advice) {
        this(kind, message, advice, null, null);
    }

    public AccountException(Kind kind, String message, String advice, Duration retryAfter, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
        this.retryAfter = retryAfter;
    }

    public Kind kind() {
        return kind;
    }

    /** For {@link Kind#LOCKED_OUT}: how long until sign-in is possible again; otherwise null. */
    public Duration retryAfter() {
        return retryAfter;
    }
}
