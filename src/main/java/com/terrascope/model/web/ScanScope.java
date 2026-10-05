package com.terrascope.model.web;

import java.net.URI;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.regex.Pattern;

/**
 * What a web review may touch. The scope lock is enforced here and nowhere relaxes it: the spider
 * must call {@link #allows(URI)} before every fetch, and the proxy records and checks only what
 * {@link #allows(URI)} permits. A URL is in scope when its origin is one of the
 * {@link #includedOrigins()}, it does not match any {@link #excludePatterns()}, and — when any
 * {@link #includePatterns()} are given — it matches one of them.
 *
 * <p>Patterns are shell-style globs matched against the whole URL: {@code *} matches any run of
 * characters, {@code ?} a single character; everything else is literal. Matching is
 * case-sensitive on the path and query, case-insensitive on scheme and host (origins are
 * normalised first).
 *
 * @param includedOrigins normalised origins ({@code scheme://host[:port]}), default ports dropped;
 *                        at least one
 * @param includePatterns optional globs a URL must match to be in scope; empty means "any path"
 * @param excludePatterns globs that remove a URL from scope even inside an included origin
 * @param maxPages        hard cap on pages the spider fetches
 * @param maxDepth        hard cap on link depth from the seed
 */
public record ScanScope(
        List<String> includedOrigins,
        List<String> includePatterns,
        List<String> excludePatterns,
        int maxPages,
        int maxDepth) {

    public static final int DEFAULT_MAX_PAGES = 250;
    public static final int DEFAULT_MAX_DEPTH = 8;

    public ScanScope {
        includedOrigins = List.copyOf(includedOrigins);
        includePatterns = List.copyOf(includePatterns);
        excludePatterns = List.copyOf(excludePatterns);
        if (includedOrigins.isEmpty()) {
            throw new IllegalArgumentException("A scope needs at least one included origin");
        }
        maxPages = Math.clamp(maxPages, 1, 10_000);
        maxDepth = Math.clamp(maxDepth, 0, 50);
    }

    /** A scope over a single origin with default caps and no path restrictions. */
    public static ScanScope ofOrigin(String origin) {
        return new ScanScope(List.of(normalizeOrigin(origin)), List.of(), List.of(),
                DEFAULT_MAX_PAGES, DEFAULT_MAX_DEPTH);
    }

    /**
     * Whether a web review may request this URL. The one gate the spider and proxy consult; a
     * {@code null} or non-absolute or non-http(s) URL is never allowed.
     */
    public boolean allows(URI uri) {
        if (uri == null || !uri.isAbsolute()) {
            return false;
        }
        String scheme = uri.getScheme();
        if (scheme == null) {
            return false;
        }
        scheme = scheme.toLowerCase(Locale.ROOT);
        if (!scheme.equals("http") && !scheme.equals("https")) {
            return false;
        }
        String origin = originOf(uri);
        if (origin == null || !includedOrigins.contains(origin)) {
            return false;
        }
        String url = canonicalUrl(uri);
        for (String glob : excludePatterns) {
            if (globMatches(glob, url)) {
                return false;
            }
        }
        if (includePatterns.isEmpty()) {
            return true;
        }
        for (String glob : includePatterns) {
            if (globMatches(glob, url)) {
                return true;
            }
        }
        return false;
    }

    /** The normalised origin of a URI, or null when it has no usable host. */
    public static String originOf(URI uri) {
        if (uri == null) {
            return null;
        }
        String scheme = uri.getScheme();
        String host = uri.getHost();
        if (scheme == null || host == null || host.isBlank()) {
            return null;
        }
        return buildOrigin(scheme, host, uri.getPort());
    }

    /** Normalises a user-typed origin or URL to {@code scheme://host[:port]}. */
    public static String normalizeOrigin(String text) {
        Objects.requireNonNull(text, "text");
        String trimmed = text.trim();
        if (!trimmed.contains("://")) {
            trimmed = "http://" + trimmed;
        }
        URI uri = URI.create(trimmed);
        String origin = originOf(uri);
        if (origin == null) {
            throw new IllegalArgumentException("Not a usable origin: " + text);
        }
        return origin;
    }

    /**
     * Whether a host is local or private (loopback, {@code *.localhost}, {@code *.test}, RFC1918,
     * link-local). Non-local origins need the explicit confirmation before the spider runs.
     */
    public static boolean isLocalHost(String host) {
        if (host == null || host.isBlank()) {
            return false;
        }
        String h = host.toLowerCase(Locale.ROOT);
        if (h.startsWith("[") && h.endsWith("]")) {
            h = h.substring(1, h.length() - 1);
        }
        if (h.equals("localhost") || h.endsWith(".localhost") || h.equals("test") || h.endsWith(".test")) {
            return true;
        }
        // IPv6 loopback, link-local (fe80::/10) and unique-local (fc00::/7); the colon guards
        // against public hostnames that merely begin with "fc"/"fd".
        if (h.equals("::1") || h.startsWith("fe80:")
                || (h.contains(":") && (h.startsWith("fc") || h.startsWith("fd")))) {
            return true;
        }
        if (h.matches("\\d{1,3}(\\.\\d{1,3}){3}")) {
            String[] p = h.split("\\.");
            int a = Integer.parseInt(p[0]);
            int b = Integer.parseInt(p[1]);
            if (a == 127 || a == 10) {
                return true;
            }
            if (a == 192 && b == 168) {
                return true;
            }
            if (a == 172 && b >= 16 && b <= 31) {
                return true;
            }
            return a == 169 && b == 254;
        }
        return false;
    }

    /** True when every included origin is local or private. */
    public boolean allLocal() {
        for (String origin : includedOrigins) {
            if (!isLocalHost(URI.create(origin).getHost())) {
                return false;
            }
        }
        return true;
    }

    /** The included origins whose host is non-local; the confirmation names these. */
    public List<String> nonLocalOrigins() {
        return includedOrigins.stream()
                .filter(o -> !isLocalHost(URI.create(o).getHost()))
                .toList();
    }

    private static String buildOrigin(String scheme, String host, int port) {
        String s = scheme.toLowerCase(Locale.ROOT);
        String h = host.toLowerCase(Locale.ROOT);
        int defaultPort = s.equals("https") ? 443 : 80;
        if (port <= 0 || port == defaultPort) {
            return s + "://" + h;
        }
        return s + "://" + h + ":" + port;
    }

    private static String canonicalUrl(URI uri) {
        String origin = originOf(uri);
        String path = uri.getRawPath();
        if (path == null || path.isEmpty()) {
            path = "/";
        }
        String query = uri.getRawQuery();
        return origin + path + (query == null ? "" : "?" + query);
    }

    private static boolean globMatches(String glob, String url) {
        return globToPattern(glob).matcher(url).matches();
    }

    private static Pattern globToPattern(String glob) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < glob.length(); i++) {
            char c = glob.charAt(i);
            switch (c) {
                case '*' -> sb.append(".*");
                case '?' -> sb.append('.');
                default -> sb.append(Pattern.quote(String.valueOf(c)));
            }
        }
        return Pattern.compile(sb.toString());
    }
}
