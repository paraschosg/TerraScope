package com.terrascope.web;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * A small robots.txt reader: the Disallow rules for {@code User-agent: *} (and a TerraScope-named
 * agent, if present). Only consulted when the user opts in. A missing or unreadable robots.txt
 * allows everything.
 */
final class RobotsTxt {

    private final List<String> disallow;

    private RobotsTxt(List<String> disallow) {
        this.disallow = disallow;
    }

    /** Allows everything. */
    static RobotsTxt allowAll() {
        return new RobotsTxt(List.of());
    }

    static RobotsTxt parse(String text) {
        if (text == null || text.isBlank()) {
            return allowAll();
        }
        List<String> rules = new ArrayList<>();
        boolean applies = false;
        for (String raw : text.split("\n")) {
            String line = raw.strip();
            int hash = line.indexOf('#');
            if (hash >= 0) {
                line = line.substring(0, hash).strip();
            }
            if (line.isEmpty()) {
                continue;
            }
            String lower = line.toLowerCase(Locale.ROOT);
            if (lower.startsWith("user-agent:")) {
                String agent = line.substring("user-agent:".length()).strip();
                applies = agent.equals("*") || agent.toLowerCase(Locale.ROOT).contains("terrascope");
            } else if (applies && lower.startsWith("disallow:")) {
                String path = line.substring("disallow:".length()).strip();
                if (!path.isEmpty()) {
                    rules.add(path);
                }
            }
        }
        return new RobotsTxt(rules);
    }

    /** Whether the path may be fetched under these rules. */
    boolean allows(String path) {
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        for (String rule : disallow) {
            if (path.startsWith(rule)) {
                return false;
            }
        }
        return true;
    }
}
