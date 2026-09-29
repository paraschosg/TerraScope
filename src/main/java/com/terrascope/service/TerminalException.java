package com.terrascope.service;

public class TerminalException extends TerraScopeException {

    public TerminalException(String message, String advice) {
        super(message, advice);
    }

    public TerminalException(String message, String advice, Throwable cause) {
        super(message, advice, cause);
    }
}
