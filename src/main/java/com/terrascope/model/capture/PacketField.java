package com.terrascope.model.capture;

import java.util.List;

/**
 * A decoded field of a packet layer.
 *
 * @param name             e.g. "Source port"
 * @param value            e.g. "443 (https)"
 * @param offset           first byte of the field within the captured bytes; -1 when the field
 *                         has no bytes
 * @param length           number of bytes; 0 when the field has no bytes
 * @param filterKey        the display-filter field that tests this value (e.g. "tcp.srcport"), or null
 * @param filterExpression complete display filter selecting packets with this value, e.g.
 *                         "tcp.srcport == 443"; null when {@code filterKey} is null
 */
public record PacketField(
        String name,
        String value,
        int offset,
        int length,
        String filterKey,
        String filterExpression,
        List<PacketField> children) {

    public PacketField {
        children = List.copyOf(children);
    }

    /** A field without children. */
    public static PacketField of(String name, String value, int offset, int length,
                                 String filterKey, String filterExpression) {
        return new PacketField(name, value, offset, length, filterKey, filterExpression, List.of());
    }

    /** A field that cannot be filtered on. */
    public static PacketField of(String name, String value, int offset, int length) {
        return new PacketField(name, value, offset, length, null, null, List.of());
    }
}
