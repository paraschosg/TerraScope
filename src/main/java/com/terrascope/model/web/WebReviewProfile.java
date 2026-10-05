package com.terrascope.model.web;

/** How a web review runs: the intercepting proxy only, or the in-scope spider. */
public enum WebReviewProfile {

    /** Only the intercepting proxy: the user browses, exchanges are observed and checked. */
    PROXY_ONLY("Proxy only"),

    /** The spider maps the site within scope and runs the same passive checks on every response. */
    SPIDER("Spider");

    private final String label;

    WebReviewProfile(String label) {
        this.label = label;
    }

    public String label() {
        return label;
    }
}
