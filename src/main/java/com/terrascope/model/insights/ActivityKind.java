package com.terrascope.model.insights;

public enum ActivityKind {
    SIGNED_IN("Signed in"),
    SCAN("Scan"),
    CAPTURE("Capture"),
    TERMINAL("Terminal"),
    TERMINAL_COMMAND("Command"),
    NEW_DEVICE("New device"),
    WIFI("Nearby networks"),
    WEB_REVIEW("Web review"),
    EXPORT("Export"),
    SETTINGS("Settings"),
    NOTICE("Notice");

    private final String label;

    ActivityKind(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
