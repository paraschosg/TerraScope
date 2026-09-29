package com.terrascope.service;

/**
 * Base of the checked exceptions services throw. The message says what happened in words a user
 * can read; {@link #advice()} says what to do about it.
 */
public class TerraScopeException extends Exception {

    private final String advice;

    public TerraScopeException(String message, String advice) {
        this(message, advice, null);
    }

    public TerraScopeException(String message, String advice, Throwable cause) {
        super(message, cause);
        this.advice = advice == null ? "" : advice;
    }

    /** One sentence telling the user what to do; empty when there is nothing to suggest. */
    public String advice() {
        return advice;
    }
}
