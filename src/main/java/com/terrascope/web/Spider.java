package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.SpiderProgress;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebForm;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewListener;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.UUID;
import java.util.concurrent.ArrayBlockingQueue;
import java.util.concurrent.BlockingQueue;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.Set;

/**
 * Maps an in-scope site by following ordinary links. It submits nothing crafted and never fetches a
 * URL that {@link ScanScope#allows(URI)} rejects — the scope lock is checked immediately before
 * every request, so an off-scope link is recorded as seen but never requested. Redirects are not
 * followed automatically; a redirect target is enqueued only when it too is in scope. Passive rules
 * run on every response.
 */
final class Spider implements SpiderJob {

    private record Item(String url, int depth) {
    }

    private final String id = UUID.randomUUID().toString();
    private final ScanScope scope;
    private final SpiderOptions options;
    private final WebReviewListener listener;
    private final HttpClient client;
    private final SiteTreeBuilder tree;
    private final java.util.function.Consumer<HttpExchange> exchangeSink;
    private final java.util.function.Consumer<WebFinding> findingSink;
    private final Map<String, HttpExchange.TlsDetails> tlsByHost = new ConcurrentHashMap<>();
    private final Map<String, RobotsTxt> robotsByOrigin = new ConcurrentHashMap<>();

    private final AtomicBoolean running = new AtomicBoolean(true);
    private final AtomicInteger fetched = new AtomicInteger();
    private final AtomicInteger findingCount = new AtomicInteger();
    private final AtomicInteger inFlight = new AtomicInteger();
    private final Set<String> visited = ConcurrentHashMap.newKeySet();
    private final BlockingQueue<Item> queue = new ArrayBlockingQueue<>(20_000);
    private final RateLimiter rateLimiter;
    private final CompletableFuture<SpiderProgress> result = new CompletableFuture<>();
    private final Object dispatch = new Object();
    private final Instant startedAt = Instant.now();
    private volatile SpiderProgress progress;

    Spider(ScanScope scope, SpiderOptions options, WebReviewListener listener, HttpClient client,
           SiteTreeBuilder tree, java.util.function.Consumer<HttpExchange> exchangeSink,
           java.util.function.Consumer<WebFinding> findingSink) {
        this.scope = scope;
        this.options = options;
        this.listener = listener;
        this.client = client;
        this.tree = tree;
        this.exchangeSink = exchangeSink;
        this.findingSink = findingSink;
        this.rateLimiter = new RateLimiter(options.requestsPerSecond());
        this.progress = SpiderProgress.starting(scope.maxPages());
    }

    String id0() {
        return id;
    }

    /** Starts the workers on the given executor and returns this job. */
    void start(java.util.concurrent.ExecutorService executor) {
        for (String origin : scope.includedOrigins()) {
            enqueue(origin + "/", 0);
        }
        int workers = options.concurrency();
        AtomicInteger liveWorkers = new AtomicInteger(workers);
        for (int i = 0; i < workers; i++) {
            executor.execute(() -> {
                try {
                    workerLoop();
                } finally {
                    if (liveWorkers.decrementAndGet() == 0) {
                        finish();
                    }
                }
            });
        }
    }

    private void workerLoop() {
        while (running.get()) {
            Item item;
            try {
                item = queue.poll(150, TimeUnit.MILLISECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return;
            }
            if (item == null) {
                if (inFlight.get() == 0 && queue.isEmpty()) {
                    return; // nothing left to do
                }
                continue;
            }
            inFlight.incrementAndGet();
            try {
                process(item);
            } catch (RuntimeException faulty) {
                log("Error on " + item.url() + ": " + faulty.getMessage());
            } finally {
                inFlight.decrementAndGet();
            }
        }
    }

    private void process(Item item) {
        if (!running.get() || fetched.get() >= scope.maxPages()) {
            return;
        }
        URI uri;
        try {
            uri = new URI(item.url());
        } catch (Exception bad) {
            return;
        }
        // SCOPE LOCK: never request a URL outside the confirmed scope.
        if (!scope.allows(uri)) {
            tree.seen(item.url(), false);
            log("Skipped off-scope " + item.url());
            return;
        }
        if (options.respectRobots() && !robotsAllows(uri)) {
            tree.seen(item.url(), true);
            log("robots.txt disallows " + uri.getRawPath());
            return;
        }
        int ordinal = fetched.incrementAndGet();
        if (ordinal > scope.maxPages()) {
            fetched.decrementAndGet();
            running.set(false);
            return;
        }
        if (!rateLimiter.acquire()) {
            return;
        }
        Instant start = Instant.now();
        HttpExchange exchange;
        try {
            HttpRequest request = HttpRequest.newBuilder(uri)
                    .timeout(Duration.ofSeconds(15))
                    .header("User-Agent", "TerraScope-WebReview/1.0 (passive; authorised testing only)")
                    .GET()
                    .build();
            HttpResponse<byte[]> response = client.send(request, HttpResponse.BodyHandlers.ofByteArray());
            HttpExchange.TlsDetails tls = uri.getScheme().equalsIgnoreCase("https") ? tlsFor(uri) : null;
            exchange = ExchangeFactory.success(HttpSource.SPIDER, "GET", item.url(),
                    List.of(), new byte[0], response.statusCode(), "",
                    HttpWire.toHeaders(response.headers()), response.body(),
                    start, Duration.between(start, Instant.now()), tls);
        } catch (Exception failed) {
            exchange = ExchangeFactory.failure(HttpSource.SPIDER, "GET", item.url(), List.of(),
                    start, Duration.between(start, Instant.now()), String.valueOf(failed.getMessage()));
        }
        tree.requested(item.url());
        dispatchExchange(exchange);
        runRules(exchange);
        if (!exchange.failed()) {
            followRedirect(exchange, item.depth());
            discover(exchange, uri, item.depth());
        }
        updateProgress("Fetched " + item.url());
    }

    private void followRedirect(HttpExchange exchange, int depth) {
        if (exchange.status() < 300 || exchange.status() >= 400) {
            return;
        }
        exchange.responseHeader("Location").ifPresent(location -> {
            try {
                URI target = URI.create(exchange.url()).resolve(location);
                maybeEnqueue(target, depth + 1);
            } catch (RuntimeException ignored) {
                // malformed Location
            }
        });
    }

    private void discover(HttpExchange exchange, URI base, int depth) {
        if (!exchange.contentType().toLowerCase(java.util.Locale.ROOT).contains("html")
                || exchange.responseBody().isBlank()) {
            return;
        }
        HtmlScan html = new HtmlScan(exchange.responseBody());
        List<WebForm> forms = new ArrayList<>();
        for (HtmlScan.RawForm form : html.forms(base)) {
            boolean overHttp = form.action().toLowerCase(java.util.Locale.ROOT).startsWith("http://");
            forms.add(new WebForm(form.method(), form.action(), form.fields(), overHttp, form.hasPassword()));
        }
        if (!forms.isEmpty()) {
            tree.addForms(exchange.url(), forms);
        }
        for (URI link : html.links(base)) {
            maybeEnqueue(link, depth + 1);
        }
    }

    private void maybeEnqueue(URI uri, int depth) {
        if (scope.allows(uri)) {
            enqueue(uri.toString(), depth);
        } else {
            tree.seen(uri.toString(), false);
        }
    }

    private void enqueue(String url, int depth) {
        if (depth > scope.maxDepth() || fetched.get() >= scope.maxPages()) {
            return;
        }
        String key = normalize(url);
        if (visited.add(key)) {
            queue.offer(new Item(url, depth));
        }
    }

    private static String normalize(String url) {
        try {
            URI uri = URI.create(url);
            String origin = ScanScope.originOf(uri);
            String path = uri.getRawPath();
            String query = uri.getRawQuery();
            return (origin == null ? url : origin) + (path == null || path.isEmpty() ? "/" : path)
                    + (query == null ? "" : "?" + query);
        } catch (RuntimeException notUri) {
            return url;
        }
    }

    private HttpExchange.TlsDetails tlsFor(URI uri) {
        String host = uri.getHost();
        int port = uri.getPort() < 0 ? 443 : uri.getPort();
        return tlsByHost.computeIfAbsent(host + ":" + port,
                k -> TlsInspector.inspect(host, port).orElse(null));
    }

    private boolean robotsAllows(URI uri) {
        String origin = ScanScope.originOf(uri);
        RobotsTxt robots = robotsByOrigin.computeIfAbsent(origin, this::fetchRobots);
        String path = uri.getRawPath();
        return robots.allows(path == null || path.isEmpty() ? "/" : path);
    }

    private RobotsTxt fetchRobots(String origin) {
        URI robotsUri = URI.create(origin + "/robots.txt");
        if (!scope.allows(robotsUri)) {
            return RobotsTxt.allowAll();
        }
        try {
            if (!rateLimiter.acquire()) {
                return RobotsTxt.allowAll();
            }
            HttpResponse<String> response = client.send(
                    HttpRequest.newBuilder(robotsUri).timeout(Duration.ofSeconds(8))
                            .header("User-Agent", "TerraScope-WebReview/1.0").GET().build(),
                    HttpResponse.BodyHandlers.ofString());
            return response.statusCode() == 200 ? RobotsTxt.parse(response.body()) : RobotsTxt.allowAll();
        } catch (Exception unreachable) {
            return RobotsTxt.allowAll();
        }
    }

    private void runRules(HttpExchange exchange) {
        for (WebFinding finding : PassiveRules.runAll(exchange)) {
            findingCount.incrementAndGet();
            tree.addFinding(finding.url(), finding.severity());
            synchronized (dispatch) {
                findingSink.accept(finding);
                listener.onFinding(finding);
            }
        }
    }

    private void dispatchExchange(HttpExchange exchange) {
        synchronized (dispatch) {
            exchangeSink.accept(exchange);
            listener.onExchange(exchange);
        }
    }

    private void updateProgress(String message) {
        int done = fetched.get();
        double fraction = Math.min(0.99, (double) done / Math.max(done + queue.size(), scope.maxPages()));
        progress = new SpiderProgress(fraction, done, queue.size(), scope.maxPages(), findingCount.get(),
                Duration.between(startedAt, Instant.now()), message);
        synchronized (dispatch) {
            listener.onProgress(progress);
            listener.onSiteTree(tree.snapshot());
        }
    }

    private void log(String line) {
        synchronized (dispatch) {
            listener.onLog(line);
        }
    }

    private void finish() {
        if (!running.compareAndSet(true, false) && result.isDone()) {
            return;
        }
        running.set(false);
        SpiderProgress finalProgress = new SpiderProgress(1.0, fetched.get(), 0, scope.maxPages(),
                findingCount.get(), Duration.between(startedAt, Instant.now()), "Finished");
        progress = finalProgress;
        synchronized (dispatch) {
            listener.onSiteTree(tree.snapshot());
            listener.onFinished(finalProgress);
        }
        result.complete(finalProgress);
    }

    // SpiderJob -------------------------------------------------------------------------------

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
