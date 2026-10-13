package com.terrascope.service;

/** The facts about this computer could not be read. The message says why, {@link #advice()} what to do. */
public class SystemInfoException extends TerraScopeException {

    public SystemInfoException(String message, String advice) {
        super(message, advice);
    }

    public SystemInfoException(String message, String advice, Throwable cause) {
        super(message, advice, cause);
    }
}
