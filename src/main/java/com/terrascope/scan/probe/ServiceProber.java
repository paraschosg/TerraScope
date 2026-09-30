package com.terrascope.scan.probe;

import com.terrascope.core.Threads;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.TlsInfo;
import com.terrascope.scan.probe.ProbeTable.Probe;

import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.Socket;
import java.net.SocketException;
import java.net.SocketTimeoutException;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.IntFunction;

/**
 * Finds out what runs on one open TCP port by listening and by light, harmless requests.
 * Thread-safe.
 *
 * <p>At most one connection per kind of probe (banner, HTTP, TLS), usually one in total, and up
 * to three more when the port speaks TLS and is asked about outdated protocol versions. Reads are
 * bounded in size and time, and every connection is closed after {@link #attemptBudgetMillis}
 * whatever the server does. The only things ever sent are a plain {@code GET /} and TLS
 * handshake messages: no credentials, no login attempt, nothing that changes the device.
 */
public final class ServiceProber {

    /** Attribute listing the outdated TLS versions a port accepted, newest first, comma separated. */
    public static final String LEGACY_TLS = "tls.legacy-versions";
    /** Attribute with the reason a TLS handshake failed on a port that speaks TLS. */
    public static final String TLS_FAILURE = "tls.handshake-failure";

    private static final int MAX_ANSWER_BYTES = 16 * 1024;
    private static final int MAX_BANNER_BYTES = 2048;
    private static final int BANNER_COMPLETION_MILLIS = 80;
    private static final int ANSWER_SILENCE_MILLIS = 250;

    /**
     * @param connectMillis    limit for every connection attempt
     * @param bannerWaitMillis how long to listen for a server that speaks first
     * @param answerMillis     how long to wait for the answer to a request or for a handshake
     */
    public record Timeouts(int connectMillis, int bannerWaitMillis, int answerMillis) {
    }

    /**
     * @param service what the port is; never null
     * @param steps   what each probe found, in order, in words for the scan log
     */
    public record Detection(ServiceInfo service, List<String> steps) {

        public Detection {
            steps = List.copyOf(steps);
        }
    }

    private record Attempt(ServiceInfo service, String note, boolean asksForTls, TlsInfo tls, String tlsFailure) {

        static Attempt found(ServiceInfo service, String note) {
            return new Attempt(service, note, false, service.tls(), null);
        }

        static Attempt nothing(String note) {
            return new Attempt(null, note, false, null, null);
        }

        static Attempt asksForTls(String note) {
            return new Attempt(null, note, true, null, null);
        }
    }

    private final Timeouts timeouts;
    private final TlsInspector inspector;
    private final LegacyTlsProbe legacyTls;
    private final IntFunction<String> portNames;

    /** @param portNames the conventional service name of a TCP port, or null; used when nothing answered */
    public ServiceProber(Timeouts timeouts, TlsInspector inspector, IntFunction<String> portNames) {
        this.timeouts = timeouts;
        this.inspector = inspector;
        this.legacyTls = new LegacyTlsProbe(timeouts.connectMillis(), timeouts.answerMillis());
        this.portNames = portNames;
    }

    /**
     * @param hostName the name the user gave for the host, used for SNI and the Host header, or null
     */
    public Detection probe(InetAddress host, int port, String hostName) {
        List<Probe> order = new ArrayList<>(ProbeTable.orderFor(port));
        List<String> steps = new ArrayList<>();
        ServiceInfo found = null;
        TlsInfo tlsSeen = null;
        String tlsFailure = null;
        boolean askedForTls = false;
        for (int i = 0; i < order.size() && found == null && !Thread.currentThread().isInterrupted(); i++) {
            Probe probe = order.get(i);
            Attempt attempt = attempt(probe, host, port, hostName);
            steps.add(probe.name().toLowerCase(Locale.ROOT) + ": " + attempt.note());
            found = attempt.service();
            tlsSeen = attempt.tls() != null ? attempt.tls() : tlsSeen;
            tlsFailure = attempt.tlsFailure() != null ? attempt.tlsFailure() : tlsFailure;
            if (attempt.asksForTls()) {
                askedForTls = true;
                if (order.indexOf(Probe.TLS) > i + 1) {
                    order.remove(Probe.TLS);
                    order.add(i + 1, Probe.TLS);
                }
            }
        }
        if (found == null) {
            found = fromWhatIsLeft(port, tlsSeen, askedForTls, tlsFailure);
        }
        if (tlsSeen != null || tlsFailure != null) {
            found = withLegacyVersions(found, host, port, hostName, steps);
        }
        return new Detection(found, steps);
    }

    private Attempt attempt(Probe probe, InetAddress host, int port, String hostName) {
        try {
            return switch (probe) {
                case BANNER -> listen(host, port);
                case HTTP -> askInHttp(host, port, hostName);
                case TLS -> askThroughTls(host, port, hostName);
            };
        } catch (IOException e) {
            return Attempt.nothing(describe(e));
        }
    }

    private ServiceInfo fromWhatIsLeft(int port, TlsInfo tlsSeen, boolean askedForTls, String tlsFailure) {
        String tableName = portNames.apply(port);
        if (tlsSeen != null) {
            return new ServiceInfo(tableName == null ? "ssl" : "ssl/" + tableName, null, null,
                    "TLS service, application protocol not recognised", null, 7, "tls", tlsSeen, Map.of());
        }
        if (tlsFailure != null || askedForTls) {
            Map<String, String> attributes = tlsFailure == null ? Map.of() : Map.of(TLS_FAILURE, tlsFailure);
            return new ServiceInfo("ssl", null, null, "asks for TLS, but the handshake failed", null, 5, "tls", null,
                    attributes);
        }
        return tableName != null ? ServiceInfo.fromTable(tableName) : ServiceInfo.unknown();
    }

    private ServiceInfo withLegacyVersions(ServiceInfo service, InetAddress host, int port, String hostName,
                                           List<String> steps) {
        List<String> versions = legacyTls.acceptedVersions(host, port, hostName);
        if (versions.isEmpty()) {
            steps.add("tls versions: nothing older than TLS 1.2 accepted");
            return service;
        }
        steps.add("tls versions: still accepts " + String.join(", ", versions));
        Map<String, String> attributes = new LinkedHashMap<>(service.attributes());
        attributes.put(LEGACY_TLS, String.join(",", versions));
        return new ServiceInfo(service.name(), service.product(), service.version(), service.extraInfo(),
                service.banner(), service.confidence(), service.method(), service.tls(), attributes);
    }

    /**
     * A connected socket that is closed at the latest after {@link #attemptBudgetMillis}, so that a
     * server that trickles its answer a byte at a time cannot hold a probe for longer.
     */
    private Socket connect(InetAddress host, int port) throws IOException {
        Socket socket = new Socket();
        try {
            socket.connect(new InetSocketAddress(host, port), timeouts.connectMillis());
            socket.setTcpNoDelay(true);
            Threads.timer().schedule(() -> closeQuietly(socket), attemptBudgetMillis(), TimeUnit.MILLISECONDS);
            return socket;
        } catch (IOException e) {
            socket.close();
            throw e;
        }
    }

    private Attempt listen(InetAddress host, int port) throws IOException {
        try (Socket socket = connect(host, port)) {
            byte[] buffer = new byte[MAX_BANNER_BYTES];
            int read = readBanner(socket, buffer, timeouts.bannerWaitMillis());
            if (read == 0) {
                return Attempt.nothing("silent for " + timeouts.bannerWaitMillis() + " ms");
            }
            if (read < 0) {
                return Attempt.nothing("closed without sending anything");
            }
            return recognise(buffer, read, port, "greeting");
        }
    }

    private Attempt askInHttp(InetAddress host, int port, String hostName) throws IOException {
        try (Socket socket = connect(host, port)) {
            socket.getOutputStream().write(HttpParser.request(hostHeader(host, port, hostName)));
            socket.getOutputStream().flush();
            byte[] buffer = new byte[MAX_ANSWER_BYTES];
            int read = readAnswer(socket, buffer, timeouts.answerMillis());
            if (read <= 0) {
                return Attempt.nothing(read < 0 ? "closed without an answer"
                        : "no answer to GET within " + timeouts.answerMillis() + " ms");
            }
            ServiceInfo http = HttpParser.parse(buffer, read, null);
            if (http != null && refusesPlainHttp(http)) {
                return Attempt.asksForTls("HTTP 400: this port wants TLS");
            }
            return recognise(buffer, read, port, "answer to GET");
        }
    }

    /** Web servers answer plain HTTP on a TLS port with "400 The plain HTTP request was sent to HTTPS port". */
    private static boolean refusesPlainHttp(ServiceInfo http) {
        String title = http.attributes().getOrDefault(HttpParser.TITLE, "").toLowerCase(Locale.ROOT);
        return "400".equals(http.attributes().get(HttpParser.STATUS)) && title.contains("https port");
    }

    private static Attempt recognise(byte[] data, int length, int port, String what) {
        ServiceInfo http = HttpParser.parse(data, length, null);
        if (http != null) {
            return Attempt.found(http, "HTTP " + http.attributes().get(HttpParser.STATUS));
        }
        ServiceInfo banner = BannerParser.parse(data, length, port);
        if (banner == null) {
            return Attempt.nothing(length + " bytes of " + what + " not recognised: \""
                    + BannerParser.sanitise(data, length) + "\"");
        }
        if (BannerParser.TLS_ALERT.equals(banner.name())) {
            return Attempt.asksForTls("answered with a TLS alert");
        }
        return Attempt.found(banner, banner.name() + " recognised from its " + what);
    }

    private Attempt askThroughTls(InetAddress host, int port, String hostName) throws IOException {
        Socket connected = connect(host, port);
        TlsInspector.Handshake handshake;
        try {
            handshake = inspector.handshake(connected, host.getHostAddress(), port, hostName, timeouts.answerMillis());
        } catch (SSLHandshakeException e) {
            if (!answeredInTls(e)) {
                return Attempt.nothing("no TLS: " + describe(e));
            }
            return new Attempt(null, "handshake failed: " + clean(e.getMessage()), false, null, clean(e.getMessage()));
        } catch (IOException e) {
            return Attempt.nothing("no TLS: " + describe(e));
        }
        TlsInfo tls = handshake.info();
        try (Socket socket = handshake.socket()) {
            byte[] buffer = new byte[MAX_ANSWER_BYTES];
            int wait = Math.min(ProbeTable.tlsBannerWaitMillis(port), timeouts.bannerWaitMillis());
            int read = wait == 0 ? 0 : readBanner(socket, buffer, wait);
            if (read > 0) {
                ServiceInfo banner = BannerParser.parse(buffer, read, port);
                if (banner != null) {
                    return Attempt.found(overTls(banner, tls), "TLS, then the greeting of " + banner.name());
                }
            }
            if (read == 0) {
                socket.getOutputStream().write(HttpParser.request(hostHeader(host, port, hostName)));
                socket.getOutputStream().flush();
                read = readAnswer(socket, buffer, timeouts.answerMillis());
                ServiceInfo http = read > 0 ? HttpParser.parse(buffer, read, tls) : null;
                if (http != null) {
                    return Attempt.found(http,
                            tls.protocol() + ", HTTP " + http.attributes().get(HttpParser.STATUS));
                }
            }
            return new Attempt(null, tls.protocol() + " handshake done, application protocol not recognised", false,
                    tls, null);
        } catch (IOException e) {
            return new Attempt(null, tls.protocol() + " handshake done, then " + describe(e), false, tls, null);
        }
    }

    /**
     * Whether a failed handshake shows that the port speaks TLS: the server answered with TLS
     * messages the client could not accept. A server that closed, reset or stayed silent says
     * nothing about TLS.
     */
    static boolean answeredInTls(SSLHandshakeException failure) {
        for (Throwable cause = failure.getCause(); cause != null; cause = cause.getCause()) {
            if (cause instanceof EOFException || cause instanceof SocketException
                    || cause instanceof SocketTimeoutException) {
                return false;
            }
        }
        String message = failure.getMessage() == null ? "" : failure.getMessage().toLowerCase(Locale.ROOT);
        return !message.contains("terminated the handshake") && !message.contains("connection reset");
    }

    private static ServiceInfo overTls(ServiceInfo plain, TlsInfo tls) {
        return new ServiceInfo(plain.name() + "s", plain.product(), plain.version(), plain.extraInfo(), plain.banner(),
                plain.confidence(), "tls+banner", tls, plain.attributes());
    }

    /**
     * Waits for the first bytes, then keeps reading for a moment so that a greeting that arrives
     * in two segments is complete.
     *
     * @return bytes read; 0 for silence; -1 when the server closed before sending anything
     */
    private static int readBanner(Socket socket, byte[] buffer, int waitMillis) throws IOException {
        InputStream in = socket.getInputStream();
        socket.setSoTimeout(Math.max(1, waitMillis));
        int total;
        try {
            total = in.read(buffer, 0, buffer.length);
        } catch (SocketTimeoutException e) {
            return 0;
        }
        if (total <= 0) {
            return -1;
        }
        socket.setSoTimeout(BANNER_COMPLETION_MILLIS);
        try {
            while (total < buffer.length && !containsLineEnd(buffer, total)) {
                int read = in.read(buffer, total, buffer.length - total);
                if (read <= 0) {
                    break;
                }
                total += read;
            }
        } catch (IOException e) {
            // A timeout or a reset after the greeting: what arrived is the greeting.
        }
        return total;
    }

    /**
     * Reads until the server closes, the buffer is full, the time is up or the server has been
     * silent for a moment after sending something.
     *
     * @return bytes read; 0 for silence; -1 when the server closed before sending anything
     */
    private static int readAnswer(Socket socket, byte[] buffer, int totalMillis) throws IOException {
        InputStream in = socket.getInputStream();
        long deadline = System.nanoTime() + totalMillis * 1_000_000L;
        int total = 0;
        while (total < buffer.length) {
            long leftMillis = (deadline - System.nanoTime()) / 1_000_000;
            if (leftMillis <= 0) {
                break;
            }
            socket.setSoTimeout((int) Math.max(1, total == 0 ? leftMillis : Math.min(leftMillis, ANSWER_SILENCE_MILLIS)));
            int read;
            try {
                read = in.read(buffer, total, buffer.length - total);
            } catch (SocketTimeoutException e) {
                break;
            } catch (IOException e) {
                if (total > 0) {
                    break;
                }
                throw e;
            }
            if (read < 0) {
                return total == 0 ? -1 : total;
            }
            total += read;
        }
        return total;
    }

    /** The longest one probe may keep a connection: connecting, listening and two answers. */
    long attemptBudgetMillis() {
        return (long) timeouts.connectMillis() + timeouts.bannerWaitMillis() + 2L * timeouts.answerMillis();
    }

    private static void closeQuietly(Socket socket) {
        try {
            socket.close();
        } catch (IOException e) {
            // The probe is over either way.
        }
    }

    private static boolean containsLineEnd(byte[] data, int length) {
        for (int i = 0; i < length; i++) {
            if (data[i] == '\n') {
                return true;
            }
        }
        return false;
    }

    private static String hostHeader(InetAddress host, int port, String hostName) {
        String name = hostName != null && !hostName.isBlank() ? hostName : host.getHostAddress();
        return (name.indexOf(':') >= 0 ? "[" + name + "]" : name) + ":" + port;
    }

    private static String describe(IOException e) {
        return e.getClass().getSimpleName() + (e.getMessage() == null ? "" : ": " + clean(e.getMessage()));
    }

    private static String clean(String message) {
        return message == null ? "" : HttpParser.clean(message, 200);
    }
}
