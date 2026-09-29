package com.terrascope.scan.spec;

/** A ranking of the TCP ports most often found open: nmap's measured one, or the built-in table. */
public interface TopPorts {

    /**
     * Up to {@code count} TCP ports, most often open first. Fewer when the ranking does not know
     * that many.
     */
    int[] topTcp(int count);

    /** Where the ranking comes from, in words for the user. */
    String source();
}
