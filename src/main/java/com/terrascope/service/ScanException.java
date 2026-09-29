package com.terrascope.service;

public class ScanException extends TerraScopeException {

    public enum Kind {
        ENGINE_UNAVAILABLE, NEEDS_ADMINISTRATOR, PUBLIC_TARGETS_NOT_CONFIRMED, NOT_ACKNOWLEDGED, ALREADY_RUNNING,
        ENGINE_FAILED
    }

    private final Kind kind;

    public ScanException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public ScanException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
