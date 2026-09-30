package com.terrascope.capture.dissect;

/** What kind of value a display-filter field holds; decides which values and operators fit. */
public enum FieldType {
    /** A non-negative whole number; all six comparison operators. */
    NUMBER("a number"),
    /** A header flag, compared with 1 or 0 (also true or false). */
    FLAG("1 or 0"),
    /** An IPv4 address or a network such as 192.168.1.0/24; equal and not equal only. */
    IPV4("an IPv4 address"),
    /** An IPv6 address or a network such as fe80::/10; equal and not equal only. */
    IPV6("an IPv6 address"),
    /** A MAC address; equal and not equal only. */
    MAC("a MAC address"),
    /** Text, compared without regard to case; equal, not equal and contains. */
    TEXT("text");

    private final String phrase;

    FieldType(String phrase) {
        this.phrase = phrase;
    }

    /** The type in words that complete "… needs …", e.g. "a number". */
    public String phrase() {
        return phrase;
    }
}
