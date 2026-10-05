package com.terrascope.web;

import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Threads;
import com.terrascope.service.AccountService;
import com.terrascope.service.WebReviewService;

import java.time.Clock;
import java.util.Objects;

/**
 * The passive web-review engine: the intercepting proxy, the scope-locked spider, the passive rules
 * and the manual resender. Created by {@code Wiring.production()}. Closing it stops the proxy and any
 * running spider.
 */
public final class WebModule implements AutoCloseable {

    private final WebReviewEngine engine;

    private WebModule(WebReviewEngine engine) {
        this.engine = engine;
    }

    /** The module on this computer. The local CA is created lazily on first use. */
    public static WebModule create(AppPaths paths, EventBus events, AccountService accounts) {
        Objects.requireNonNull(paths, "paths");
        Objects.requireNonNull(events, "events");
        Objects.requireNonNull(accounts, "accounts");
        WebReviewEngine engine = new WebReviewEngine(paths.home(), events, accounts, Clock.systemUTC(), Threads.io());
        return new WebModule(engine);
    }

    public WebReviewService webReviews() {
        return engine;
    }

    @Override
    public void close() {
        engine.close();
    }
}
