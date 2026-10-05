package com.terrascope.web;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.core.Subscription;
import com.terrascope.model.Availability;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.ManualRequest;
import com.terrascope.model.web.ProxyStatus;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebHeader;
import com.terrascope.service.AccountService;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewException;
import com.terrascope.service.WebReviewListener;
import com.terrascope.service.WebReviewService;

import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Path;
import java.security.cert.X509Certificate;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;

/**
 * The real passive web-review engine: it owns the intercepting proxy, the scope-locked spider, the
 * manual resender and the session's exchanges, findings and site tree. Thread-safe; never touches
 * JavaFX. It publishes proxy and review events, enforces the authorised-use gate and the non-local
 * confirmation, and stops everything when the user signs out.
 */
public final class WebReviewEngine implements WebReviewService, AutoCloseable {

    private final Path homeDir;
    private final EventBus events;
    private final AccountService accounts;
    private final Clock clock;
    private final ExecutorService executor;
    private final HttpClient spiderClient;
    private final Subscription signOut;

    private final List<HttpExchange> exchanges = new CopyOnWriteArrayList<>();
    private final List<WebFinding> findings = new CopyOnWriteArrayList<>();
    private volatile SiteTreeBuilder tree = new SiteTreeBuilder();

    private volatile CertificateAuthority ca;
    private volatile InterceptingProxy proxy;
    private volatile ProxyStatus proxyStatus = ProxyStatus.stopped();
    private volatile String proxyJobId = "";
    private volatile List<String> proxyOrigins = List.of();
    private volatile Spider spider;
    private volatile Availability availability;

    public WebReviewEngine(Path homeDir, EventBus events, AccountService accounts, Clock clock,
                           ExecutorService executor) {
        this.homeDir = homeDir;
        this.events = events;
        this.accounts = accounts;
        this.clock = clock;
        this.executor = executor;
        this.spiderClient = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15))
                .sslContext(trustAll())
                .build();
        this.signOut = events.subscribe(Events.SignedOut.class, e -> signedOut());
    }

    @Override
    public Availability availability() {
        Availability cached = availability;
        if (cached != null) {
            return cached;
        }
        try {
            ca();
            cached = Availability.ready("Web review ready · local CA installed under .terrascope");
        } catch (Exception e) {
            cached = Availability.missing("Web review cannot start",
                    "The local certificate authority could not be created: " + e.getMessage(),
                    "Check that the TerraScope home folder is writable.");
        }
        availability = cached;
        return cached;
    }

    @Override
    public synchronized ProxyStatus startProxy(ScanScope scope, WebReviewListener listener)
            throws WebReviewException {
        requireAcknowledged();
        try {
            CertificateAuthority authority = ca();
            if (proxy != null) {
                proxy.close();
            }
            InterceptingProxy started = new InterceptingProxy(scope, authority, listener, tree,
                    exchanges::add, findings::add, executor);
            int port = started.start(proxyStatus.port() > 0 ? 0 : 0);
            this.proxy = started;
            this.proxyStatus = new ProxyStatus(true, "127.0.0.1", port, authority.caSubject(),
                    authority.caCertificatePath(), false);
            this.proxyJobId = java.util.UUID.randomUUID().toString();
            this.proxyOrigins = scope.includedOrigins();
            events.publish(new Events.ProxyStarted("127.0.0.1", port, clock.instant()));
            events.publish(new Events.WebReviewStarted(proxyJobId, scope.includedOrigins(), false, clock.instant()));
            return proxyStatus;
        } catch (WebReviewException e) {
            throw e;
        } catch (Exception e) {
            throw new WebReviewException(WebReviewException.Kind.PROXY_FAILED,
                    "The proxy could not start: " + e.getMessage(),
                    "Check that the listen port is free and the home folder is writable.", e);
        }
    }

    @Override
    public synchronized void stopProxy() {
        if (proxy != null) {
            proxy.close();
            proxy = null;
            proxyStatus = ProxyStatus.stopped();
            events.publish(new Events.ProxyStopped(clock.instant()));
            if (!proxyJobId.isEmpty()) {
                events.publish(new Events.WebReviewFinished(proxyJobId, proxyOrigins, false,
                        exchanges.size(), List.copyOf(findings), clock.instant()));
                proxyJobId = "";
            }
        }
    }

    @Override
    public ProxyStatus proxyStatus() {
        return proxyStatus;
    }

    @Override
    public synchronized SpiderJob spider(ScanScope scope, SpiderOptions options, boolean nonLocalConfirmed,
                                         WebReviewListener listener) throws WebReviewException {
        requireAcknowledged();
        if (spider != null && spider.running()) {
            throw new WebReviewException(WebReviewException.Kind.ALREADY_RUNNING,
                    "A spider is already running.", "Stop it before starting another.");
        }
        if (!scope.allLocal() && !nonLocalConfirmed) {
            throw new WebReviewException(WebReviewException.Kind.CONFIRM_NON_LOCAL,
                    "This target is not on your own machine.",
                    "Confirm you own or are authorised to test " + String.join(", ", scope.nonLocalOrigins()) + ".");
        }
        Spider started = new Spider(scope, options, listener, spiderClient, tree, exchanges::add, findings::add);
        this.spider = started;
        events.publish(new Events.WebReviewStarted(started.id(), scope.includedOrigins(), true, clock.instant()));
        started.result().whenComplete((progress, error) ->
                events.publish(new Events.WebReviewFinished(started.id(), scope.includedOrigins(), true,
                        exchanges.size(), List.copyOf(findings), clock.instant())));
        started.start(executor);
        return started;
    }

    @Override
    public Optional<SpiderJob> running() {
        Spider current = spider;
        return current != null && current.running() ? Optional.of(current) : Optional.empty();
    }

    @Override
    public HttpExchange send(ManualRequest request, ScanScope scope) throws WebReviewException {
        URI uri;
        try {
            uri = URI.create(request.url());
        } catch (RuntimeException bad) {
            throw new WebReviewException(WebReviewException.Kind.ENGINE_FAILED, "That URL is not valid.",
                    "Check the URL and try again.");
        }
        if (!scope.allows(uri)) {
            throw new WebReviewException(WebReviewException.Kind.OUT_OF_SCOPE,
                    "That URL is outside the scope.", "Add its origin to the scope before sending.");
        }
        Instant start = clock.instant();
        try {
            HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20));
            HttpRequest.BodyPublisher publisher = request.body().isEmpty()
                    ? HttpRequest.BodyPublishers.noBody()
                    : HttpRequest.BodyPublishers.ofString(request.body());
            builder.method(request.method(), publisher);
            for (WebHeader h : request.headers()) {
                try {
                    builder.header(h.name(), h.value());
                } catch (IllegalArgumentException restricted) {
                    // skip headers the JDK client forbids setting
                }
            }
            HttpResponse<byte[]> response = spiderClient.send(builder.build(),
                    HttpResponse.BodyHandlers.ofByteArray());
            HttpExchange.TlsDetails tls = uri.getScheme().equalsIgnoreCase("https")
                    ? TlsInspector.inspect(uri.getHost(), uri.getPort() < 0 ? 443 : uri.getPort()).orElse(null) : null;
            HttpExchange exchange = ExchangeFactory.success(HttpSource.MANUAL, request.method(), request.url(),
                    request.headers(), request.body().getBytes(java.nio.charset.StandardCharsets.UTF_8),
                    response.statusCode(), "", HttpWire.toHeaders(response.headers()), response.body(),
                    start, Duration.between(start, clock.instant()), tls);
            exchanges.add(exchange);
            tree.requested(exchange.url());
            for (WebFinding finding : PassiveRules.runAll(exchange)) {
                findings.add(finding);
                tree.addFinding(finding.url(), finding.severity());
            }
            return exchange;
        } catch (Exception e) {
            HttpExchange exchange = ExchangeFactory.failure(HttpSource.MANUAL, request.method(), request.url(),
                    request.headers(), start, Duration.between(start, clock.instant()),
                    String.valueOf(e.getMessage()));
            exchanges.add(exchange);
            return exchange;
        }
    }

    @Override
    public SiteNode siteTree() {
        return tree.snapshot();
    }

    @Override
    public List<WebFinding> findings() {
        return List.copyOf(findings);
    }

    @Override
    public List<HttpExchange> exchanges() {
        return List.copyOf(exchanges);
    }

    @Override
    public synchronized void clear() {
        exchanges.clear();
        findings.clear();
        tree = new SiteTreeBuilder();
    }

    /** The local CA; also used by tests and the UI's CA helper. */
    public CertificateAuthority certificateAuthority() throws WebReviewException {
        try {
            return ca();
        } catch (Exception e) {
            throw new WebReviewException(WebReviewException.Kind.PROXY_FAILED,
                    "The local certificate authority is unavailable: " + e.getMessage(),
                    "Check that the home folder is writable.", e);
        }
    }

    private CertificateAuthority ca() throws Exception {
        CertificateAuthority current = ca;
        if (current == null) {
            synchronized (this) {
                current = ca;
                if (current == null) {
                    current = CertificateAuthority.loadOrCreate(homeDir);
                    ca = current;
                }
            }
        }
        return current;
    }

    private void requireAcknowledged() throws WebReviewException {
        boolean acknowledged = accounts.current()
                .map(s -> s.user().authorizedUseAcknowledged())
                .orElse(false);
        if (!acknowledged) {
            throw new WebReviewException(WebReviewException.Kind.NOT_ACKNOWLEDGED,
                    "You have not acknowledged the authorised-use notice.",
                    "Acknowledge that you only review sites you own or are authorised to test.");
        }
    }

    private void signedOut() {
        Spider current = spider;
        if (current != null) {
            current.stop();
        }
        stopProxy();
        clear();
    }

    @Override
    public void close() {
        signOut.close();
        Spider current = spider;
        if (current != null) {
            current.stop();
        }
        if (proxy != null) {
            proxy.close();
        }
    }

    private static SSLContext trustAll() {
        try {
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(null, new TrustManager[]{new X509TrustManager() {
                @Override
                public void checkClientTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public void checkServerTrusted(X509Certificate[] chain, String authType) {
                }

                @Override
                public X509Certificate[] getAcceptedIssuers() {
                    return new X509Certificate[0];
                }
            }}, new java.security.SecureRandom());
            return context;
        } catch (Exception e) {
            throw new IllegalStateException("Cannot build spider TLS context", e);
        }
    }
}
