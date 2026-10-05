package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.ManualRequest;
import com.terrascope.model.web.ProxyStatus;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.WebFinding;

import java.util.List;
import java.util.Optional;

/**
 * A passive web-application review: an intercepting proxy the user browses through, a scope-locked
 * spider, passive checks and a manual request resender. Thread-safe; never touches JavaFX. This
 * tier sends no attack payloads — the spider follows ordinary links and submits nothing crafted,
 * and the proxy only relays what the user browses.
 *
 * <p>Publishes {@code WebReviewStarted}/{@code WebReviewFinished} and {@code ProxyStarted}/
 * {@code ProxyStopped} on the {@code EventBus}. A running proxy and spider are stopped when the
 * user signs out.
 *
 * <p>The <strong>scope lock</strong> is absolute: the spider never requests a URL outside the
 * {@link ScanScope}, and {@link #send} refuses an out-of-scope URL. Off-scope links are recorded
 * in the site tree as seen but never fetched.
 */
public interface WebReviewService {

    /** Whether the engine can be used on this computer. */
    Availability availability();

    /**
     * Starts the intercepting proxy for this scope and returns its listen port and CA details.
     * The proxy relays whatever the user browses but only records and checks what the scope
     * allows. Idempotent in effect: if the proxy already runs, its scope is updated.
     *
     * @throws WebReviewException NOT_ACKNOWLEDGED; PROXY_FAILED when the socket or CA cannot be set up
     */
    ProxyStatus startProxy(ScanScope scope, WebReviewListener listener) throws WebReviewException;

    /** Stops the proxy if it is running. Idempotent. */
    void stopProxy();

    /** The proxy status now. */
    ProxyStatus proxyStatus();

    /**
     * Starts a scope-locked spider. Returns as soon as the job exists; discovery runs on
     * background threads and streams through the listener.
     *
     * @throws WebReviewException NOT_ACKNOWLEDGED; CONFIRM_NON_LOCAL when a non-local origin is in
     *                            scope and {@code nonLocalConfirmed} is false; ALREADY_RUNNING
     */
    SpiderJob spider(ScanScope scope, SpiderOptions options, boolean nonLocalConfirmed, WebReviewListener listener)
            throws WebReviewException;

    /** The spider running now, if any. One spider runs at a time. */
    Optional<SpiderJob> running();

    /**
     * Sends a request the user composed in the manual viewer and returns the exchange. The request
     * is observed and checked like any other.
     *
     * @throws WebReviewException OUT_OF_SCOPE when the URL is not in {@code scope}; ENGINE_FAILED
     */
    HttpExchange send(ManualRequest request, ScanScope scope) throws WebReviewException;

    /** The site tree discovered so far in this session; {@link SiteNode#empty()} when nothing yet. */
    SiteNode siteTree();

    /** All findings reported in this session, newest last. */
    List<WebFinding> findings();

    /** All exchanges observed in this session, newest last. */
    List<HttpExchange> exchanges();

    /** Forgets all exchanges, findings and the site tree of this session. */
    void clear();

    /** A service for a context without a web-review engine: never available, never runs. */
    static WebReviewService absent() {
        return new WebReviewService() {
            private static final Availability NONE = Availability.missing(
                    "Web review is not part of this setup",
                    "TerraScope was started without its web-review engine.", "Restart TerraScope.");

            @Override
            public Availability availability() {
                return NONE;
            }

            @Override
            public ProxyStatus startProxy(ScanScope scope, WebReviewListener listener) throws WebReviewException {
                throw unavailable();
            }

            @Override
            public void stopProxy() {
            }

            @Override
            public ProxyStatus proxyStatus() {
                return ProxyStatus.stopped();
            }

            @Override
            public SpiderJob spider(ScanScope scope, SpiderOptions options, boolean nonLocalConfirmed,
                                    WebReviewListener listener) throws WebReviewException {
                throw unavailable();
            }

            @Override
            public Optional<SpiderJob> running() {
                return Optional.empty();
            }

            @Override
            public HttpExchange send(ManualRequest request, ScanScope scope) throws WebReviewException {
                throw unavailable();
            }

            @Override
            public SiteNode siteTree() {
                return SiteNode.empty();
            }

            @Override
            public List<WebFinding> findings() {
                return List.of();
            }

            @Override
            public List<HttpExchange> exchanges() {
                return List.of();
            }

            @Override
            public void clear() {
            }

            private WebReviewException unavailable() {
                return new WebReviewException(WebReviewException.Kind.ENGINE_FAILED, NONE.reason(), NONE.advice());
            }
        };
    }
}
