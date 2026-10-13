package com.terrascope.service;

/** Something about processes could not be read or done. The message says why, {@link #advice()} what to do. */
public class ProcessException extends TerraScopeException {

    public enum Kind {
        /** Process monitoring is not available on this computer. */
        NOT_AVAILABLE,
        /** The process has exited (or its id now belongs to another process). */
        GONE,
        /** Windows refused: the process belongs to another user or to Windows. */
        ACCESS_DENIED,
        /** TerraScope will not end it: Windows itself, or TerraScope. */
        PROTECTED,
        FAILED
    }

    private final Kind kind;

    public ProcessException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public ProcessException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
