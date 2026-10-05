package com.terrascope.web;

import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.WebForm;

import java.net.URI;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/**
 * Builds the discovered site tree from the URLs seen during a review. Thread-safe. A URL that was
 * fetched is marked {@code requested}; an off-scope link is recorded as seen but never requested, so
 * the tree shows the whole attack surface without ever stepping outside scope.
 */
public final class SiteTreeBuilder {

    private static final class Page {
        boolean requested;
        boolean inScope;
        final java.util.LinkedHashSet<String> queryParams = new java.util.LinkedHashSet<>();
        final List<WebForm> forms = new ArrayList<>();
        int findingCount;
        Severity worst;
    }

    private final Map<String, Page> pages = new LinkedHashMap<>();

    /** Records that a URL was fetched (in scope). */
    public synchronized void requested(String url) {
        page(url, true).requested = true;
    }

    /** Records a link that was seen; {@code inScope} false means it was never fetched. */
    public synchronized void seen(String url, boolean inScope) {
        page(url, inScope);
    }

    public synchronized void addForms(String url, List<WebForm> forms) {
        page(url, true).forms.addAll(forms);
    }

    public synchronized void addFinding(String url, Severity severity) {
        Page page = page(url, true);
        page.findingCount++;
        if (page.worst == null || severity.ordinal() > page.worst.ordinal()) {
            page.worst = severity;
        }
    }

    private Page page(String url, boolean inScope) {
        String key = normalize(url);
        Page page = pages.computeIfAbsent(key, k -> new Page());
        page.inScope = page.inScope || inScope;
        recordQuery(url, page);
        return page;
    }

    private static void recordQuery(String url, Page page) {
        try {
            String query = URI.create(url).getRawQuery();
            if (query != null && !query.isBlank()) {
                for (String pair : query.split("&")) {
                    int eq = pair.indexOf('=');
                    page.queryParams.add(eq >= 0 ? pair.substring(0, eq) : pair);
                }
            }
        } catch (RuntimeException ignored) {
            // not a parseable URL; skip query extraction
        }
    }

    private static String normalize(String url) {
        try {
            URI uri = URI.create(url);
            String origin = com.terrascope.model.web.ScanScope.originOf(uri);
            if (origin == null) {
                return url;
            }
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            return origin + path;
        } catch (RuntimeException notUri) {
            return url;
        }
    }

    /** An immutable snapshot of the tree as it stands now. */
    public synchronized SiteNode snapshot() {
        // group pages under their origin, then split the path into segments
        Node root = new Node("", "");
        for (Map.Entry<String, Page> entry : pages.entrySet()) {
            String url = entry.getKey();
            Page page = entry.getValue();
            URI uri;
            try {
                uri = URI.create(url);
            } catch (RuntimeException bad) {
                continue;
            }
            String origin = com.terrascope.model.web.ScanScope.originOf(uri);
            if (origin == null) {
                continue;
            }
            Node originNode = root.child(origin, origin);
            String path = uri.getRawPath();
            if (path == null || path.isEmpty()) {
                path = "/";
            }
            Node current = originNode;
            String[] segments = path.split("/");
            StringBuilder built = new StringBuilder(origin);
            for (String segment : segments) {
                if (segment.isEmpty()) {
                    continue;
                }
                built.append('/').append(segment);
                current = current.child(segment, built.toString());
            }
            current.page = page;
            current.url = url;
        }
        return root.toSiteNode();
    }

    private static final class Node {
        final String label;
        String url;
        Page page;
        final Map<String, Node> children = new TreeMap<>();

        Node(String label, String url) {
            this.label = label;
            this.url = url;
        }

        Node child(String label, String url) {
            return children.computeIfAbsent(label, k -> new Node(label, url));
        }

        SiteNode toSiteNode() {
            List<SiteNode> childNodes = new ArrayList<>();
            Severity worst = page != null ? page.worst : null;
            int findingCount = page != null ? page.findingCount : 0;
            for (Node child : children.values()) {
                SiteNode sn = child.toSiteNode();
                childNodes.add(sn);
                if (sn.worstSeverity() != null
                        && (worst == null || sn.worstSeverity().ordinal() > worst.ordinal())) {
                    worst = sn.worstSeverity();
                }
            }
            boolean inScope = page == null || page.inScope;
            boolean requested = page != null && page.requested;
            List<String> queryParams = page != null ? new ArrayList<>(page.queryParams) : List.of();
            List<WebForm> forms = page != null ? List.copyOf(page.forms) : List.of();
            return new SiteNode(label, url == null ? "" : url, childNodes, queryParams, forms,
                    inScope, requested, worst, findingCount);
        }
    }
}
