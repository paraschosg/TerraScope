package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebForm;
import com.terrascope.model.web.WebHeader;
import com.terrascope.service.WebReviewListener;

import javax.net.ssl.KeyManagerFactory;
import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLSocket;
import javax.net.ssl.TrustManager;
import javax.net.ssl.X509TrustManager;
import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.net.InetAddress;
import java.net.ServerSocket;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.security.KeyStore;
import java.security.cert.Certificate;
import java.security.cert.X509Certificate;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * A local intercepting HTTP(S) proxy the user points a browser at. It relays whatever the user
 * browses so browsing works, and records and runs passive rules only on in-scope exchanges. For
 * https it answers the browser with a leaf certificate signed on the fly by the local
 * {@link CertificateAuthority} (the browser must trust that CA), decrypts, forwards upstream with the
 * JDK HttpClient and relays the response back. It listens only on a loopback address.
 *
 * <p>This is interception by design and by the user's explicit choice; it still sends nothing of its
 * own beyond relaying the user's own requests to the sites being browsed.
 */
final class InterceptingProxy implements AutoCloseable {

    private final ScanScope scope;
    private final CertificateAuthority ca;
    private final WebReviewListener listener;
    private final SiteTreeBuilder tree;
    private final java.util.function.Consumer<HttpExchange> exchangeSink;
    private final java.util.function.Consumer<WebFinding> findingSink;
    private final ExecutorService executor;
    private final HttpClient upstream;
    private final Map<String, SSLContext> serverContexts = new ConcurrentHashMap<>();
    private final Map<String, HttpExchange.TlsDetails> tlsByHost = new ConcurrentHashMap<>();
    private final Object dispatch = new Object();

    private ServerSocket serverSocket;
    private final AtomicBoolean running = new AtomicBoolean();
    private volatile int port;

    InterceptingProxy(ScanScope scope, CertificateAuthority ca, WebReviewListener listener, SiteTreeBuilder tree,
                      java.util.function.Consumer<HttpExchange> exchangeSink,
                      java.util.function.Consumer<WebFinding> findingSink, ExecutorService executor) {
        this.scope = scope;
        this.ca = ca;
        this.listener = listener;
        this.tree = tree;
        this.exchangeSink = exchangeSink;
        this.findingSink = findingSink;
        this.executor = executor;
        this.upstream = HttpClient.newBuilder()
                .followRedirects(HttpClient.Redirect.NEVER)
                .connectTimeout(Duration.ofSeconds(15))
                .sslContext(trustAllContext())
                .build();
    }

    /** Binds to loopback on {@code requestedPort} (0 for an ephemeral port) and starts accepting. */
    int start(int requestedPort) throws IOException {
        serverSocket = new ServerSocket(requestedPort, 50, InetAddress.getByName("127.0.0.1"));
        port = serverSocket.getLocalPort();
        running.set(true);
        executor.execute(this::acceptLoop);
        return port;
    }

    int port() {
        return port;
    }

    private void acceptLoop() {
        while (running.get()) {
            Socket socket;
            try {
                socket = serverSocket.accept();
            } catch (IOException stopped) {
                return;
            }
            executor.execute(() -> handle(socket));
        }
    }

    private void handle(Socket socket) {
        try (socket) {
            socket.setSoTimeout(30_000);
            InputStream in = socket.getInputStream();
            OutputStream out = socket.getOutputStream();
            HttpIo.RequestHead head = HttpIo.readRequestHead(in);
            if (head == null) {
                return;
            }
            if (head.method().equalsIgnoreCase("CONNECT")) {
                handleConnect(head, socket, out);
            } else {
                handlePlain(head, in, out);
            }
        } catch (IOException | RuntimeException ignored) {
            // a dropped browser connection is normal; nothing to do
        }
    }

    private void handleConnect(HttpIo.RequestHead head, Socket socket, OutputStream rawOut) throws IOException {
        String[] hostPort = head.target().split(":", 2);
        String host = hostPort[0];
        int targetPort = hostPort.length > 1 ? parsePort(hostPort[1]) : 443;
        rawOut.write("HTTP/1.1 200 Connection Established\r\n\r\n".getBytes(java.nio.charset.StandardCharsets.US_ASCII));
        rawOut.flush();

        SSLContext context = serverContexts.computeIfAbsent(host, this::serverContextFor);
        if (context == null) {
            return;
        }
        SSLSocket tls = (SSLSocket) context.getSocketFactory()
                .createSocket(socket, host, targetPort, false);
        tls.setUseClientMode(false);
        try {
            tls.startHandshake();
            InputStream in = tls.getInputStream();
            OutputStream out = tls.getOutputStream();
            HttpIo.RequestHead request = HttpIo.readRequestHead(in);
            if (request == null) {
                return;
            }
            String authority = host + (targetPort == 443 ? "" : ":" + targetPort);
            String url = "https://" + authority + request.target();
            byte[] body = HttpIo.readBody(in, HttpIo.contentLength(request.headers()));
            relay(request.method(), url, request.headers(), body, out, host, targetPort, true);
        } finally {
            tls.close();
        }
    }

    private void handlePlain(HttpIo.RequestHead head, InputStream in, OutputStream out) throws IOException {
        String target = head.target();
        String url;
        if (target.startsWith("http://") || target.startsWith("https://")) {
            url = target;
        } else {
            // origin-form request straight to the proxy; build from Host header
            String hostHeader = HttpIo.header(head.headers(), "Host");
            url = "http://" + hostHeader + target;
        }
        byte[] body = HttpIo.readBody(in, HttpIo.contentLength(head.headers()));
        URI uri = URI.create(url);
        String host = uri.getHost();
        int p = uri.getPort() < 0 ? 80 : uri.getPort();
        relay(head.method(), url, head.headers(), body, out, host, p, false);
    }

    private void relay(String method, String url, List<WebHeader> requestHeaders, byte[] body, OutputStream out,
                       String host, int targetPort, boolean https) throws IOException {
        Instant start = Instant.now();
        URI uri;
        try {
            uri = URI.create(url);
        } catch (RuntimeException bad) {
            HttpIo.writeSimple(out, 502, "Bad Gateway", "Invalid URL");
            return;
        }
        try {
            HttpRequest request = buildUpstreamRequest(method, uri, requestHeaders, body);
            HttpResponse<byte[]> response = upstream.send(request, HttpResponse.BodyHandlers.ofByteArray());
            List<WebHeader> responseHeaders = HttpWire.toHeaders(response.headers());
            HttpIo.writeResponse(out, response.statusCode(), "", responseHeaders, response.body());

            if (scope.allows(uri)) {
                HttpExchange.TlsDetails tls = https ? tlsFor(host, targetPort) : null;
                HttpExchange exchange = ExchangeFactory.success(HttpSource.PROXY, method, url, requestHeaders, body,
                        response.statusCode(), "", responseHeaders, response.body(),
                        start, Duration.between(start, Instant.now()), tls);
                record(exchange, uri);
            }
        } catch (Exception failed) {
            try {
                HttpIo.writeSimple(out, 502, "Bad Gateway", "TerraScope proxy could not reach the site.");
            } catch (IOException ignored) {
                // client already gone
            }
            if (scope.allows(uri)) {
                record(ExchangeFactory.failure(HttpSource.PROXY, method, url, requestHeaders, start,
                        Duration.between(start, Instant.now()), String.valueOf(failed.getMessage())), uri);
            }
        }
    }

    private void record(HttpExchange exchange, URI uri) {
        tree.requested(exchange.url());
        synchronized (dispatch) {
            exchangeSink.accept(exchange);
            listener.onExchange(exchange);
        }
        if (!exchange.failed() && exchange.contentType().toLowerCase(Locale.ROOT).contains("html")) {
            HtmlScan html = new HtmlScan(exchange.responseBody());
            List<WebForm> forms = new java.util.ArrayList<>();
            for (HtmlScan.RawForm form : html.forms(uri)) {
                forms.add(new WebForm(form.method(), form.action(), form.fields(),
                        form.action().toLowerCase(Locale.ROOT).startsWith("http://"), form.hasPassword()));
            }
            if (!forms.isEmpty()) {
                tree.addForms(exchange.url(), forms);
            }
            for (URI link : html.links(uri)) {
                tree.seen(link.toString(), scope.allows(link));
            }
        }
        for (WebFinding finding : PassiveRules.runAll(exchange)) {
            tree.addFinding(finding.url(), finding.severity());
            synchronized (dispatch) {
                findingSink.accept(finding);
                listener.onFinding(finding);
            }
        }
        synchronized (dispatch) {
            listener.onSiteTree(tree.snapshot());
        }
    }

    private HttpRequest buildUpstreamRequest(String method, URI uri, List<WebHeader> headers, byte[] body) {
        HttpRequest.Builder builder = HttpRequest.newBuilder(uri).timeout(Duration.ofSeconds(20));
        HttpRequest.BodyPublisher publisher = body == null || body.length == 0
                ? HttpRequest.BodyPublishers.noBody() : HttpRequest.BodyPublishers.ofByteArray(body);
        builder.method(method, publisher);
        for (WebHeader h : headers) {
            if (isRestricted(h.name())) {
                continue;
            }
            try {
                builder.header(h.name(), h.value());
            } catch (IllegalArgumentException restricted) {
                // skip headers the JDK client forbids setting
            }
        }
        return builder.build();
    }

    private static boolean isRestricted(String name) {
        return switch (name.toLowerCase(Locale.ROOT)) {
            case "host", "connection", "content-length", "transfer-encoding", "upgrade", "keep-alive",
                 "proxy-connection", "proxy-authorization", "expect", "te", "trailer" -> true;
            default -> false;
        };
    }

    private SSLContext serverContextFor(String host) {
        try {
            CertificateAuthority.LeafMaterial leaf = ca.leafFor(host);
            KeyStore ks = KeyStore.getInstance("PKCS12");
            ks.load(null, null);
            char[] password = "terrascope".toCharArray();
            ks.setKeyEntry("leaf", leaf.privateKey(), password,
                    new Certificate[]{leaf.certificate(), ca.caCertificate()});
            KeyManagerFactory kmf = KeyManagerFactory.getInstance(KeyManagerFactory.getDefaultAlgorithm());
            kmf.init(ks, password);
            SSLContext context = SSLContext.getInstance("TLS");
            context.init(kmf.getKeyManagers(), null, null);
            return context;
        } catch (Exception e) {
            return null;
        }
    }

    private HttpExchange.TlsDetails tlsFor(String host, int targetPort) {
        return tlsByHost.computeIfAbsent(host + ":" + targetPort,
                k -> TlsInspector.inspect(host, targetPort).orElse(null));
    }

    private static int parsePort(String text) {
        try {
            return Integer.parseInt(text.trim());
        } catch (NumberFormatException bad) {
            return 443;
        }
    }

    private static SSLContext trustAllContext() {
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
            throw new IllegalStateException("Cannot build upstream TLS context", e);
        }
    }

    @Override
    public void close() {
        running.set(false);
        if (serverSocket != null) {
            try {
                serverSocket.close();
            } catch (IOException ignored) {
                // closing anyway
            }
        }
    }
}
