package com.terrascope.data;

import com.terrascope.model.scan.ScanRequest;

import java.util.Locale;
import java.util.TreeSet;

/**
 * Decides whether two target or port specifications are the same: they are when their
 * comma-separated parts, trimmed and lower-cased, form the same set. The key is that set, sorted
 * and joined, so equal keys mean the same specification. Empty parts do not count.
 */
final class SpecKey {

    private SpecKey() {
    }

    static String of(String specification) {
        if (specification == null) {
            return "";
        }
        TreeSet<String> parts = new TreeSet<>();
        for (String part : specification.split(",")) {
            String cleaned = part.strip().toLowerCase(Locale.ROOT);
            if (!cleaned.isEmpty()) {
                parts.add(cleaned);
            }
        }
        return String.join(",", parts);
    }

    static String ofTargets(ScanRequest request) {
        return of(request.targets());
    }

    /** A request that does not scan ports ignores its ports specification, and so does its key. */
    static String ofPorts(ScanRequest request) {
        return request.scanPorts() ? of(request.ports()) : "";
    }
}
