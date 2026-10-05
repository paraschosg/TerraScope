package com.terrascope.web;

import com.sun.net.httpserver.HttpServer;
import com.sun.net.httpserver.HttpsConfigurator;
import com.sun.net.httpserver.HttpsServer;
import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.WebFinding;
import com.terrascope.service.WebReviewListener;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.TrustManagerFactory;
import java.io.IOException;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The proxy signs a leaf certificate on the fly and relays a request to a local https server, and
 * records only in-scope exchanges. All traffic targets 127.0.0.1/localhost only.
 */
class InterceptingProxyTest {

    private final ExecutorService executor = Executors.newVirtualThreadPerTaskExecutor();
    private HttpsServer target;
    private HttpServer offScope;
    private InterceptingProxy proxy;

    @AfterEach
    void tearDown() {
        if (proxy != null) {
            proxy.close();
        }
        if (target != null) {
            target.stop(0);
        }
        if (offScope != null) {
            offScope.stop(0);
        }
        executor.shutdownNow();
    }

    @Test
    void signsLeafAndRelaysHttps() throws Exception {
        Path home = Files.createTempDirectory("tsproxy");
        CertificateAuthority ca = CertificateAuthority.loadOrCreate(home);

        target = HttpsServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        target.setHttpsConfigurator(new HttpsConfigurator(serverContext(ca, "localhost")));
        target.createContext("/", ex -> {
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.getResponseHeaders().add("Set-Cookie", "sid=secret123");
            byte[] b = "<html><body>secure page</body></html>".getBytes(StandardCharsets.UTF_8);
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        target.start();
        int targetPort = target.getAddress().getPort();
        String origin = "https://localhost:" + targetPort;

        List<HttpExchange> exchanges = new CopyOnWriteArrayList<>();
        List<WebFinding> findings = new CopyOnWriteArrayList<>();
        WebReviewListener listener = new WebReviewListener() {
            @Override
            public void onExchange(HttpExchange e) {
                exchanges.add(e);
            }

            @Override
            public void onFinding(WebFinding f) {
                findings.add(f);
            }
        };

        proxy = new InterceptingProxy(ScanScope.ofOrigin(origin), ca, listener, new SiteTreeBuilder(),
                e -> { }, f -> { }, executor);
        int proxyPort = proxy.start(0);

        HttpClient client = HttpClient.newBuilder()
                .sslContext(trustingContext(ca))
                .proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", proxyPort)))
                .connectTimeout(Duration.ofSeconds(10))
                .build();

        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(origin + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode());
        assertTrue(response.body().contains("secure page"), "body relayed back through the proxy");

        // recording happens after the response is flushed to the client; wait for it
        waitUntil(() -> exchanges.stream().anyMatch(e -> e.https())
                && findings.stream().anyMatch(f -> f.code().equals("cookie-missing-flags")));

        // the proxy observed and checked the in-scope https exchange
        assertTrue(exchanges.stream().anyMatch(e -> e.url().startsWith("https://localhost:")),
                "an https exchange was recorded");
        HttpExchange recorded = exchanges.stream().filter(e -> e.https()).findFirst().orElseThrow();
        assertNotNull(recorded.tlsDetails().orElse(null), "TLS details captured for the https exchange");
        // Set-Cookie value is redacted in the stored exchange
        assertTrue(recorded.responseHeaders("Set-Cookie").stream().noneMatch(v -> v.contains("secret123")),
                "cookie value must be redacted in stored evidence");
        assertTrue(findings.stream().anyMatch(f -> f.code().equals("cookie-missing-flags")),
                "cookie finding fired on the relayed response");
    }

    @Test
    void relaysButDoesNotRecordOffScope() throws Exception {
        Path home = Files.createTempDirectory("tsproxy2");
        CertificateAuthority ca = CertificateAuthority.loadOrCreate(home);

        offScope = HttpServer.create(new InetSocketAddress(InetAddress.getByName("127.0.0.1"), 0), 0);
        offScope.createContext("/", ex -> {
            byte[] b = "off scope body".getBytes(StandardCharsets.UTF_8);
            ex.getResponseHeaders().add("Content-Type", "text/html");
            ex.sendResponseHeaders(200, b.length);
            try (OutputStream os = ex.getResponseBody()) {
                os.write(b);
            }
        });
        offScope.start();
        int offPort = offScope.getAddress().getPort();
        String offOrigin = "http://127.0.0.1:" + offPort;

        List<HttpExchange> exchanges = new CopyOnWriteArrayList<>();
        proxy = new InterceptingProxy(ScanScope.ofOrigin("http://in-scope.test"), ca,
                new WebReviewListener() {
                    @Override
                    public void onExchange(HttpExchange e) {
                        exchanges.add(e);
                    }
                }, new SiteTreeBuilder(), e -> { }, f -> { }, executor);
        int proxyPort = proxy.start(0);

        HttpClient client = HttpClient.newBuilder()
                .proxy(ProxySelector.of(new InetSocketAddress("127.0.0.1", proxyPort)))
                .connectTimeout(Duration.ofSeconds(10))
                .build();
        HttpResponse<String> response = client.send(
                HttpRequest.newBuilder(URI.create(offOrigin + "/")).GET().build(),
                HttpResponse.BodyHandlers.ofString());

        assertEquals(200, response.statusCode(), "the proxy relays whatever the user browses");
        assertTrue(response.body().contains("off scope body"));
        assertFalse(exchanges.stream().anyMatch(e -> e.url().contains("" + offPort)),
                "an off-scope exchange is relayed but never recorded or checked");
    }

    private static void waitUntil(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long deadline = System.nanoTime() + Duration.ofSeconds(5).toNanos();
        while (System.nanoTime() < deadline) {
            if (condition.getAsBoolean()) {
                return;
            }
            Thread.sleep(25);
        }
    }

    private static SSLContext serverContext(CertificateAuthority ca, String host) throws Exception {
        CertificateAuthority.LeafMaterial leaf = ca.leafFor(host);
        KeyStore ks = KeyStore.getInstance("PKCS12");
        ks.load(null, null);
        char[] pw = "pw".toCharArray();
        ks.setKeyEntry("k", leaf.privateKey(), pw, new Certificate[]{leaf.certificate(), ca.caCertificate()});
        KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
        kmf.init(ks, pw);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(kmf.getKeyManagers(), null, null);
        return ctx;
    }

    private static SSLContext trustingContext(CertificateAuthority ca) throws Exception {
        KeyStore ts = KeyStore.getInstance("PKCS12");
        ts.load(null, null);
        ts.setCertificateEntry("ca", ca.caCertificate());
        TrustManagerFactory tmf = TrustManagerFactory.getInstance(TrustManagerFactory.getDefaultAlgorithm());
        tmf.init(ts);
        SSLContext ctx = SSLContext.getInstance("TLS");
        ctx.init(null, tmf.getTrustManagers(), null);
        return ctx;
    }
}
