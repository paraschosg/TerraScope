package com.terrascope.service;

/** A target, port or argument specification cannot be used. */
public class InvalidSpecException extends TerraScopeException {

    public enum Field { TARGETS, PORTS, NMAP_ARGUMENTS, OTHER }

    private final Field field;
    private final int position;
    private final String token;

    public InvalidSpecException(Field field, String message, String advice, int position) {
        this(field, message, advice, position, null);
    }

    public InvalidSpecException(Field field, String message, String advice, int position, String token) {
        super(message, advice);
        this.field = field;
        this.position = position;
        this.token = token;
    }

    public Field field() {
        return field;
    }

    /**
     * For TARGETS and PORTS: 0-based character position within {@code ScanRequest.targets()} or
     * {@code ScanRequest.ports()} (both trimmed). For NMAP_ARGUMENTS: index of the offending
     * element of {@code ScanRequest.extraNmapArguments()}. -1 when unknown.
     */
    public int position() {
        return position;
    }

    /** The offending part exactly as it appears in the field, or null when the problem concerns the whole field. */
    public String token() {
        return token;
    }
}
