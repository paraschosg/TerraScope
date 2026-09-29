package com.terrascope.model.capture;

/**
 * A field the display filter understands, for completion and help.
 *
 * @param name        e.g. "tcp.port"
 * @param description e.g. "TCP source or destination port"
 * @param example     e.g. "tcp.port == 443"
 */
public record FilterField(String name, String description, String example) {
}
