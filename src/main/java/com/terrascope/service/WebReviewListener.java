package com.terrascope.service;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderProgress;
import com.terrascope.model.web.WebFinding;

/**
 * Live view of a web review. Called on background threads, never concurrently for one job, in
 * order. Implementations must return quickly and hop to the JavaFX thread themselves.
 *
 * <p>The proxy and the spider both drive a listener: the proxy streams exchanges and findings as
 * the user browses; the spider also reports progress and a final tree.
 */
public interface WebReviewListener {

    /** An exchange was observed (proxy, spider or manual) and is in scope. */
    default void onExchange(HttpExchange exchange) {
    }

    /** A passive check reported a finding. */
    default void onFinding(WebFinding finding) {
    }

    /** The discovered site tree changed; a fresh immutable snapshot. */
    default void onSiteTree(SiteNode root) {
    }

    /** Spider progress, at most about ten times per second. */
    default void onProgress(SpiderProgress progress) {
    }

    /** A line for the log: fetched URLs, skipped off-scope links, robots decisions, warnings. */
    default void onLog(String line) {
    }

    /** The spider finished (completed, cancelled or failed). Not called for the proxy. */
    default void onFinished(SpiderProgress finalProgress) {
    }
}
