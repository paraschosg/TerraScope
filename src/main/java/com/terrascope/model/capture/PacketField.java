package com.terrascope.model.capture;

import java.util.List;

/**
 * A decoded field of a packet layer.
 *
 * @param name      e.g. "Source port"
 * @param value     e.g. "443 (https)"
 * @param offset    first byte of the field within the packet; -1 when the field has no bytes
 * @param length    number of bytes; 0 when the field has no bytes
 * @param filterKey the display-filter field that tests this value (e.g. "tcp.srcport"), or null
 */
public record PacketField(
        String name,
        String value,
        int offset,
        int length,
        String filterKey,
        List<PacketField> children) {

    public PacketField {
        children = List.copyOf(children);
    }

    public static PacketField of(String name, String value, int offset, int length, String filterKey) {
        return new PacketField(name, value, offset, length, filterKey, List.of());
    }
}
