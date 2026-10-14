package com.terrascope.service;

/** Intrusion detection could not do something. The message says why, {@link #advice()} what to do. */
public class IdsException extends TerraScopeException {

    public enum Kind {
        NOT_AVAILABLE,
        /** Live watching needs the capture driver (Npcap). */
        CAPTURE_UNAVAILABLE,
        /** A session is already running. */
        BUSY,
        /** The rules file could not be read, or has no rule TerraScope can run. */
        BAD_RULES,
        FAILED
    }

    private final Kind kind;

    public IdsException(Kind kind, String message, String advice) {
        this(kind, message, advice, null);
    }

    public IdsException(Kind kind, String message, String advice, Throwable cause) {
        super(message, advice, cause);
        this.kind = kind;
    }

    public Kind kind() {
        return kind;
    }
}
