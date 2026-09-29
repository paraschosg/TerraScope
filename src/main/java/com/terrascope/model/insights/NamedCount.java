package com.terrascope.model.insights;

/** A label with a quantity, e.g. a protocol and its packet count. */
public record NamedCount(String name, long count) {
}
