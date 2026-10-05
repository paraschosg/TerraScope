package com.terrascope.model.web;

/** Where an {@link HttpExchange} came from. */
public enum HttpSource {

    /** The user browsed through the intercepting proxy. */
    PROXY("Proxy"),

    /** The spider fetched an in-scope link. */
    SPIDER("Spider"),

    /** The user replayed a request from the manual request viewer. */
    MANUAL("Manual");

    private final String label;

    HttpSource(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
