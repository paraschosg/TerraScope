package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.core.Threads;
import com.terrascope.model.Availability;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.ManualRequest;
import com.terrascope.model.web.ProxyStatus;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.SpiderProgress;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebForm;
import com.terrascope.model.web.WebHeader;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewException;
import com.terrascope.service.WebReviewListener;
import com.terrascope.service.WebReviewService;
import com.terrascope.web.PassiveRules;
import com.terrascope.web.SiteTreeBuilder;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A believable passive web review of one sample site ({@value #SAMPLE_ORIGIN}) for demo mode and
 * screenshots. The findings are produced by the real {@link PassiveRules} run against crafted
 * exchanges, so the demo shows exactly what the engine would report. Nothing touches the network.
 * Thread-safe.
 */
public final class SampleWebReviewService implements WebReviewService {

    public static final String SAMPLE_ORIGIN = "http://demo-shop.test";

    private final EventBus events;
    private final SampleTime time;
    private final List<HttpExchange> exchanges = new ArrayList<>();
    private final List<WebFinding> findings = new ArrayList<>();
    private final SiteTreeBuilder tree = new SiteTreeBuilder();
    private volatile ProxyStatus proxy = ProxyStatus.stopped();
    private volatile SampleJob current;

    SampleWebReviewService(EventBus events, SampleTime time) {
        this.events = events;
        this.time = time;
        seed();
    }

    @Override
    public Availability availability() {
        return Availability.ready("Web review ready");
    }

    @Override
    public synchronized ProxyStatus startProxy(ScanScope scope, WebReviewListener listener) {
        proxy = new ProxyStatus(true, "127.0.0.1", 8080, "TerraScope Local CA",
                Path.of(System.getProperty("user.home"), ".terrascope", "web-ca.crt"), false);
        events.publish(new Events.ProxyStarted("127.0.0.1", 8080, time.now()));
        events.publish(new Events.WebReviewStarted(UUID.randomUUID().toString(),
                scope.includedOrigins(), false, time.now()));
        return proxy;
    }

    @Override
    public synchronized void stopProxy() {
        if (proxy.running()) {
            proxy = ProxyStatus.stopped();
            events.publish(new Events.ProxyStopped(time.now()));
        }
    }

    @Override
    public ProxyStatus proxyStatus() {
        return proxy;
    }

    @Override
    public synchronized SpiderJob spider(ScanScope scope, SpiderOptions options, boolean nonLocalConfirmed,
                                         WebReviewListener listener) throws WebReviewException {
        if (current != null && current.running.get()) {
            throw new WebReviewException(WebReviewException.Kind.ALREADY_RUNNING,
                    "A spider is already running.", "Stop it before starting another.");
        }
        if (!scope.allLocal() && !nonLocalConfirmed) {
            throw new WebReviewException(WebReviewException.Kind.CONFIRM_NON_LOCAL,
                    "This target is not local.", "Confirm you own or may test " + scope.nonLocalOrigins());
        }
        SampleJob job = new SampleJob(scope, listener);
        current = job;
        job.start();
        return job;
    }

    @Override
    public Optional<SpiderJob> running() {
        SampleJob job = current;
        return job != null && job.running.get() ? Optional.of(job) : Optional.empty();
    }

    @Override
    public HttpExchange send(ManualRequest request, ScanScope scope) throws WebReviewException {
        if (!scope.allows(java.net.URI.create(request.url()))) {
            throw new WebReviewException(WebReviewException.Kind.OUT_OF_SCOPE,
                    "That URL is outside the scope.", "Add its origin to the scope first.");
        }
        return exchange(HttpSource.MANUAL, request.method(), request.url(), "text/html; charset=utf-8",
                200, "OK", List.of(new WebHeader("Content-Type", "text/html; charset=utf-8")),
                "<html><body>Replayed</body></html>");
    }

    @Override
    public synchronized SiteNode siteTree() {
        return tree.snapshot();
    }

    @Override
    public synchronized List<WebFinding> findings() {
        return List.copyOf(findings);
    }

    @Override
    public synchronized List<HttpExchange> exchanges() {
        return List.copyOf(exchanges);
    }

    @Override
    public synchronized void clear() {
        exchanges.clear();
        findings.clear();
    }

    private synchronized void seed() {
        // Home page over http: missing headers, version disclosure, no charset.
        record(exchange(HttpSource.SPIDER, "GET", SAMPLE_ORIGIN + "/", "text/html",
                200, "OK",
                List.of(new WebHeader("Content-Type", "text/html"), new WebHeader("Server", "Apache/2.4.29 (Ubuntu)")),
                "<html><body><h1>Demo Shop</h1><a href=\"/login\">Sign in</a> "
                        + "<a href=\"/products\">Products</a> <a href=\"/account\">Account</a> "
                        + "<a href=\"https://external.example.com/partner\">Partner</a></body></html>"));
        // Login page with a password form posting over http.
        record(exchange(HttpSource.SPIDER, "GET", SAMPLE_ORIGIN + "/login", "text/html; charset=utf-8",
                200, "OK", List.of(new WebHeader("Content-Type", "text/html; charset=utf-8")),
                "<html><body><form method=\"post\" action=\"http://demo-shop.test/login\">"
                        + "<input name=\"user\"><input type=\"password\" name=\"password\" autocomplete=\"on\">"
                        + "</form></body></html>"));
        // Account page: session cookie without flags, cacheable.
        record(exchange(HttpSource.SPIDER, "GET", SAMPLE_ORIGIN + "/account", "text/html; charset=utf-8",
                200, "OK", List.of(new WebHeader("Content-Type", "text/html; charset=utf-8"),
                        new WebHeader("Set-Cookie", "SESSIONID=<redacted>")),
                "<html><body>Welcome back</body></html>"));
        // API endpoint: permissive CORS.
        record(exchange(HttpSource.SPIDER, "GET", SAMPLE_ORIGIN + "/api/orders?page=1", "application/json",
                200, "OK", List.of(new WebHeader("Content-Type", "application/json"),
                        new WebHeader("Access-Control-Allow-Origin", "*")),
                "{\"orders\":[]}"));
        // A clean products page (over https for this one, all good) to show quiet rows.
        record(exchange(HttpSource.SPIDER, "GET", SAMPLE_ORIGIN + "/products", "text/html; charset=utf-8",
                200, "OK", List.of(new WebHeader("Content-Type", "text/html; charset=utf-8")),
                "<html><body>Products</body></html>"));
        // Off-scope link seen but never fetched.
        tree.seen("https://external.example.com/partner", false);
    }

    private void record(HttpExchange e) {
        exchanges.add(e);
        tree.requested(e.url());
        for (WebFinding f : PassiveRules.runAll(e)) {
            findings.add(f);
            tree.addFinding(f.url(), f.severity());
        }
        if (e.url().endsWith("/login")) {
            tree.addForms(e.url(), List.of(new WebForm("POST", SAMPLE_ORIGIN + "/login",
                    List.of("user", "password"), true, true)));
        }
    }

    private HttpExchange exchange(HttpSource source, String method, String url, String contentType,
                                 int status, String reason, List<WebHeader> headers, String body) {
        return new HttpExchange(UUID.randomUUID().toString(), source, method, url,
                List.of(new WebHeader("Host", java.net.URI.create(url).getHost())), "",
                status, reason, headers, body, contentType, body.length(),
                time.now(), Duration.ofMillis(40 + (url.length() % 60)), null, "");
    }

    private final class SampleJob implements SpiderJob {
        private final String id = UUID.randomUUID().toString();
        private final ScanScope scope;
        private final WebReviewListener listener;
        private final AtomicBoolean running = new AtomicBoolean(true);
        private final CompletableFuture<SpiderProgress> result = new CompletableFuture<>();
        private volatile SpiderProgress progress;

        SampleJob(ScanScope scope, WebReviewListener listener) {
            this.scope = scope;
            this.listener = listener;
            this.progress = SpiderProgress.starting(scope.maxPages());
        }

        void start() {
            events.publish(new Events.WebReviewStarted(id, scope.includedOrigins(), true,
                    time.now()));
            Threads.io().execute(this::run);
        }

        private void run() {
            List<HttpExchange> toReplay = exchanges();
            int total = toReplay.size();
            int done = 0;
            int found = 0;
            for (HttpExchange e : toReplay) {
                if (!running.get()) {
                    break;
                }
                done++;
                listener.onExchange(e);
                for (WebFinding f : PassiveRules.runAll(e)) {
                    found++;
                    listener.onFinding(f);
                }
                progress = new SpiderProgress((double) done / total, done, total - done, scope.maxPages(),
                        found, Duration.ofMillis(done * 120L), "Fetched " + e.url());
                listener.onProgress(progress);
                listener.onSiteTree(siteTree());
                try {
                    Thread.sleep(40);
                } catch (InterruptedException interrupted) {
                    Thread.currentThread().interrupt();
                    break;
                }
            }
            running.set(false);
            SpiderProgress finalProgress = new SpiderProgress(1.0, done, 0, scope.maxPages(), found,
                    Duration.ofMillis(done * 120L), "Done");
            progress = finalProgress;
            listener.onFinished(finalProgress);
            events.publish(new Events.WebReviewFinished(id, scope.includedOrigins(), true, done,
                    List.copyOf(findings), time.now()));
            result.complete(finalProgress);
        }

        @Override
        public String id() {
            return id;
        }

        @Override
        public SpiderProgress progress() {
            return progress;
        }

        @Override
        public boolean running() {
            return running.get();
        }

        @Override
        public void stop() {
            running.set(false);
        }

        @Override
        public CompletableFuture<SpiderProgress> result() {
            return result;
        }
    }
}
