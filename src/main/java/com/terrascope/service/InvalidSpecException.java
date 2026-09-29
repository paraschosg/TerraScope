package com.terrascope.service;

/** A target, port or argument specification cannot be used. */
public class InvalidSpecException extends TerraScopeException {

    public enum Field { TARGETS, PORTS, NMAP_ARGUMENTS, OTHER }

    private final Field field;
    private final int position;

    public InvalidSpecException(Field field, String message, String advice, int position) {
        super(message, advice);
        this.field = field;
        this.position = position;
    }

    public Field field() {
        return field;
    }

    /** 0-based character position of the problem within the field's text; -1 when unknown. */
    public int position() {
        return position;
    }
}
