package com.terrascope.web;

import com.sun.net.httpserver.HttpServer;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.SpiderOptions;
import com.terrascope.model.web.WebFinding;
import com.terrascope.service.WebReviewListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.http.HttpClient;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Executors;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The spider maps a small local site and the scope lock holds: an off-scope canary server on
 * 127.0.0.1 (a different port, so a different origin) is never contacted, even when linked and even
 * via a redirect. All traffic targets 127.0.0.1 only.
 */
class WebSpiderTest {

    private HttpServer site;
    private HttpServer canary;
    private final AtomicBoolean canaryHit = new AtomicBoolean();
    private ExecutorService executor;
    private HttpClient client;

    @BeforeEach
    void setUp() throws IOException {
        executor = Executors.newVirtualThreadPerTaskExecutor();
        client = HttpClient.newBuilder().followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(5)).build();

        canary = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        canary.createContext("/", ex -> {
            canaryHit.set(true);
            byte[] b = "should never be fetched".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        canary.start();
        int canaryPort = canary.getAddress().getPort();
        String canaryUrl = "http://127.0.0.1:" + canaryPort + "/secret";

        site = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        site.createContext("/", ex -> {
            String path = ex.getRequestURI().getPath();
            switch (path) {
                case "/" -> html(ex, "<html><body><a href=\"/a\">A</a> <a href=\"/b\">B</a> "
                        + "<a href=\"/go\">redir</a> <a href=\"" + canaryUrl + "\">off-scope</a></body></html>");
                case "/a" -> {
                    ex.getResponseHeaders().add("Set-Cookie", "sid=abc");
                    html(ex, "<html><body><a href=\"/b\">B</a></body></html>");
                }
                case "/b" -> html(ex, "<html><body>leaf</body></html>");
                case "/go" -> {
                    ex.getResponseHeaders().add("Location", canaryUrl);
                    ex.sendResponseHeaders(302, -1);
                    ex.close();
                }
                default -> {
                    ex.sendResponseHeaders(404, -1);
                    ex.close();
                }
            }
        });
        site.start();
    }

    private static void html(com.sun.net.httpserver.HttpExchange ex, String body) throws IOException {
        byte[] b = body.getBytes(StandardCharsets.UTF_8);
        ex.getResponseHeaders().add("Content-Type", "text/html");
        ex.sendResponseHeaders(200, b.length);
        try (OutputStream os = ex.getResponseBody()) {
            os.write(b);
        }
    }

    @AfterEach
    void tearDown() {
        site.stop(0);
        canary.stop(0);
        executor.shutdownNow();
    }

    @Test
    void mapsTheSiteAndNeverLeavesScope() throws Exception {
        String origin = "http://127.0.0.1:" + site.getAddress().getPort();
        ScanScope scope = ScanScope.ofOrigin(origin);
        List<HttpExchange> seenExchanges = new CopyOnWriteArrayList<>();
        List<WebFinding> seenFindings = new CopyOnWriteArrayList<>();
        SiteTreeBuilder tree = new SiteTreeBuilder();

        WebReviewListener listener = new WebReviewListener() {
            @Override
            public void onExchange(HttpExchange exchange) {
                seenExchanges.add(exchange);
            }

            @Override
            public void onFinding(WebFinding finding) {
                seenFindings.add(finding);
            }
        };

        Spider spider = new Spider(scope, SpiderOptions.defaults(), listener, client, tree,
                e -> { }, f -> { });
        spider.start(executor);
        spider.result().get(30, TimeUnit.SECONDS);

        assertFalse(canaryHit.get(), "SCOPE LOCK: the off-scope canary must never be requested");

        List<String> urls = seenExchanges.stream().map(HttpExchange::url).toList();
        assertTrue(urls.stream().anyMatch(u -> u.endsWith("/a")), "fetched /a; got " + urls);
        assertTrue(urls.stream().anyMatch(u -> u.endsWith("/b")), "fetched /b; got " + urls);
        assertTrue(urls.stream().noneMatch(u -> u.contains("/secret")),
                "off-scope URL must not be fetched; got " + urls);
        assertTrue(seenFindings.stream().anyMatch(f -> f.code().equals("cookie-missing-flags")),
                "cookie rule should fire on /a");

        SiteNode root = tree.snapshot();
        assertTrue(containsSeenOffScope(root), "off-scope link should be recorded as seen but not requested");
    }

    @Test
    void stopHaltsQuickly() throws Exception {
        String origin = "http://127.0.0.1:" + site.getAddress().getPort();
        ScanScope scope = ScanScope.ofOrigin(origin);
        Spider spider = new Spider(scope, new SpiderOptions(1.0, 1, false), new WebReviewListener() { },
                client, new SiteTreeBuilder(), e -> { }, f -> { });
        spider.start(executor);
        Thread.sleep(150);
        long t0 = System.nanoTime();
        spider.stop();
        spider.result().get(5, TimeUnit.SECONDS);
        long haltMs = (System.nanoTime() - t0) / 1_000_000L;
        assertFalse(spider.running(), "spider is stopped");
        assertTrue(haltMs < 2000, "stop should halt within about a second, took " + haltMs + "ms");
    }

    private static boolean containsSeenOffScope(SiteNode node) {
        if (node.url().contains("/secret") && !node.requested()) {
            return true;
        }
        for (SiteNode child : node.children()) {
            if (containsSeenOffScope(child)) {
                return true;
            }
        }
        return false;
    }
}
