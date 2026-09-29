package com.terrascope.service;

public class CaptureException extends TerraScopeException {

    public enum Kind {
        DRIVER_MISSING, NEEDS_ADMINISTRATOR, INTERFACE_NOT_FOUND, INVALID_CAPTURE_FILTER, INVALID_DISPLAY_FILTER,
        FILE_NOT_READABLE, FILE_NOT_WRITABLE, NOT_ACKNOWLEDGED, NO_STREAM, FAILED
    }

    private final Kind kind;

    public CaptureException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public CaptureException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
