package com.terrascope.scan.os;

import java.net.InetAddress;
import java.util.OptionalInt;

/** Reads the TTL of a ping reply. May block for up to the timeout; callers use a platform thread. */
@FunctionalInterface
public interface TtlReader {

    /** Empty when nobody answered or the TTL cannot be read. */
    OptionalInt ttlOf(InetAddress address, int timeoutMillis);
}
