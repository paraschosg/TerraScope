package com.terrascope.ui.web;

import com.terrascope.dev.Shot;
import com.terrascope.dev.ShotContext;
import com.terrascope.dev.Shots;
import com.terrascope.model.Availability;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.ManualRequest;
import com.terrascope.model.web.ProxyStatus;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.WebFinding;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewException;
import com.terrascope.service.WebReviewListener;
import com.terrascope.service.WebReviewService;
import com.terrascope.ui.history.ShotSupport;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.scene.Node;

import java.time.Duration;
import java.util.List;
import java.util.Optional;

/** Snapshot shots of the Web check screen (DESIGN §F10). */
public final class ScreenShots {

    private static final Duration WAIT = Duration.ofSeconds(20);

    private ScreenShots() {
    }

    public static void register() {
        Shots.register("web-populated", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.WEB, b -> b).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
        Shots.register("web-alerts", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.WEB, b -> b).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view(c).selectUrlEndingWith("/login");
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("web-proxy", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.WEB, b -> b).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view(c).startProxyForShot("http://demo-shop.test");
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("web-small", 1100, 700, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.WEB, b -> b).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
                c.fx(() -> {
                    view(c).selectUrlEndingWith("/account");
                    return null;
                });
                c.pause(Duration.ofMillis(400));
            }
        });
        Shots.register("web-empty", 1440, 900, new Shot() {
            public Node build(ShotContext c) {
                return ShotSupport.shell(c, ViewIds.WEB, b -> b.webReviews(emptyService())).node();
            }

            public void prepare(ShotContext c) {
                waitLoaded(c);
            }
        });
    }

    private static WebCheckView view(ShotContext c) {
        MainShell shell = ShotSupport.last();
        return c.fx(() -> (WebCheckView) shell.view(ViewIds.WEB).orElseThrow());
    }

    private static void waitLoaded(ShotContext c) {
        c.waitUntil(() -> view(c).loaded(), WAIT);
        c.pause(Duration.ofMillis(300));
    }

    /** An available web-review service with nothing observed yet, for the first-run state. */
    private static WebReviewService emptyService() {
        return new WebReviewService() {
            public Availability availability() {
                return Availability.ready("Web review ready");
            }

            public ProxyStatus startProxy(ScanScope scope, WebReviewListener listener) {
                return ProxyStatus.stopped();
            }

            public void stopProxy() {
            }

            public ProxyStatus proxyStatus() {
                return ProxyStatus.stopped();
            }

            public SpiderJob spider(ScanScope scope, SpiderOptions options, boolean nonLocalConfirmed,
                                    WebReviewListener listener) throws WebReviewException {
                throw new WebReviewException(WebReviewException.Kind.ENGINE_FAILED, "Demo", "");
            }

            public Optional<SpiderJob> running() {
                return Optional.empty();
            }

            public HttpExchange send(ManualRequest request, ScanScope scope) throws WebReviewException {
                throw new WebReviewException(WebReviewException.Kind.ENGINE_FAILED, "Demo", "");
            }

            public SiteNode siteTree() {
                return SiteNode.empty();
            }

            public List<WebFinding> findings() {
                return List.of();
            }

            public List<HttpExchange> exchanges() {
                return List.of();
            }

            public void clear() {
            }
        };
    }
}
