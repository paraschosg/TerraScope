package com.terrascope.model.web;

import com.terrascope.model.scan.Severity;

import java.util.List;
import java.util.Optional;

/**
 * One node of the discovered site tree: a path segment of an in-scope origin, its child segments,
 * the query parameter names seen at it, the forms found on it and how it rates. The tree is an
 * immutable snapshot; the engine rebuilds it as discovery proceeds.
 *
 * @param label       the segment shown in the tree (an origin at the root, else a path segment)
 * @param url         the absolute URL this node stands for, or empty for a grouping node
 * @param children    child nodes, ordered
 * @param queryParams distinct query parameter names observed at this URL
 * @param forms       forms discovered on this page
 * @param inScope     whether this URL is inside the session scope (off-scope links are shown but
 *                    were never requested)
 * @param requested   whether an exchange for this URL exists (it was fetched or browsed)
 * @param worstSeverity the most serious finding at this node or below, if any
 * @param findingCount findings at this node (not its children)
 */
public record SiteNode(
        String label,
        String url,
        List<SiteNode> children,
        List<String> queryParams,
        List<WebForm> forms,
        boolean inScope,
        boolean requested,
        Severity worstSeverity,
        int findingCount) {

    public SiteNode {
        children = List.copyOf(children);
        queryParams = List.copyOf(queryParams);
        forms = List.copyOf(forms);
        label = label == null ? "" : label;
        url = url == null ? "" : url;
    }

    public Optional<Severity> worst() {
        return Optional.ofNullable(worstSeverity);
    }

    /** Count of nodes in this subtree, including this one. */
    public int size() {
        int n = 1;
        for (SiteNode child : children) {
            n += child.size();
        }
        return n;
    }

    /** An empty root with no children, for a session that has discovered nothing yet. */
    public static SiteNode empty() {
        return new SiteNode("", "", List.of(), List.of(), List.of(), true, false, null, 0);
    }
}
