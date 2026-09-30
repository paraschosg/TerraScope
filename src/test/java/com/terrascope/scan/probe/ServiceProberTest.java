package com.terrascope.scan.probe;

import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.scan.LoopbackServices;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import javax.net.ssl.SSLContext;
import javax.net.ssl.SSLHandshakeException;
import java.io.EOFException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.stream.Stream;

import static com.terrascope.scan.LoopbackServices.LOOPBACK;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Service detection against services started on 127.0.0.1 for this test. */
class ServiceProberTest {

    private static final ServiceProber.Timeouts TIMEOUTS = new ServiceProber.Timeouts(1_000, 300, 800);

    @TempDir
    static Path certificates;

    private static LoopbackServices services;
    private static SSLContext valid;
    private static SSLContext expired;

    private final ServiceProber prober = new ServiceProber(TIMEOUTS, new TlsInspector(Clock.systemUTC()),
            port -> port == 80 ? "http" : null);

    @BeforeAll
    static void startServices() throws Exception {
        services = new LoopbackServices();
        valid = LoopbackServices.selfSigned(certificates, false);
        expired = LoopbackServices.selfSigned(certificates, true);
    }

    @AfterAll
    static void stopServices() {
        services.close();
    }

    @Test
    void sshBanner() throws Exception {
        ServiceProber.Detection detection =
                prober.probe(LOOPBACK, services.banner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n"), null);
        ServiceInfo ssh = detection.service();
        assertEquals("ssh", ssh.name());
        assertEquals("OpenSSH", ssh.product());
        assertEquals("9.6p1", ssh.version());
        assertEquals("banner", ssh.method());
        assertEquals("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5", ssh.banner());
        assertEquals(1, detection.steps().size(), "one connection was enough");
    }

    @Test
    void plainHttpOnAnOddPort() throws Exception {
        ServiceInfo http = prober.probe(LOOPBACK, services.http("nginx/1.24.0", "Test page"), null).service();
        assertEquals("http", http.name());
        assertEquals("nginx", http.product());
        assertEquals("Test page", http.attributes().get(HttpParser.TITLE));
        assertNull(http.tls());
    }

    @Test
    void httpsWithASelfSignedCertificate() throws Exception {
        ServiceProber.Detection detection = prober.probe(LOOPBACK, services.https(valid, "Secure page"), "localhost");
        ServiceInfo https = detection.service();
        assertEquals("https", https.name());
        assertEquals("tls+http", https.method());
        assertEquals("Secure page", https.attributes().get(HttpParser.TITLE));
        assertNotNull(https.tls());
        assertTrue(https.tls().selfSigned());
        assertFalse(https.tls().expired());
        assertEquals("CN=terrascope-test", https.tls().subject());
        assertTrue(https.tls().protocol().startsWith("TLSv1."));
        assertEquals(64, https.tls().sha256Fingerprint().length());
        assertNull(https.attributes().get(ServiceProber.LEGACY_TLS), "the JDK server refuses TLS 1.1 and older");
        assertTrue(detection.steps().stream().anyMatch(step -> step.startsWith("tls versions")));
    }

    @Test
    void expiredCertificateIsReportedAsExpired() throws Exception {
        ServiceInfo https = prober.probe(LOOPBACK, services.https(expired, "Old page"), null).service();
        assertTrue(https.tls().expired());
        assertTrue(https.tls().notAfter().isBefore(Clock.systemUTC().instant()));
    }

    @Test
    void aPortThatClosesAtOnceIsNeitherTlsNorAnything() throws Exception {
        ServiceInfo nothing = prober.probe(LOOPBACK, services.closing(), null).service();
        assertEquals("unknown", nothing.name());
        assertNull(nothing.attributes().get(ServiceProber.TLS_FAILURE), "closing proves nothing about TLS");
    }

    @Test
    void aSilentPortCostsNoMoreThanItsWaits() throws Exception {
        long started = System.nanoTime();
        ServiceInfo silent = prober.probe(LOOPBACK, services.silent(), null).service();
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertEquals("unknown", silent.name());
        assertNull(silent.attributes().get(ServiceProber.TLS_FAILURE));
        assertTrue(millis < TIMEOUTS.bannerWaitMillis() + 2L * TIMEOUTS.answerMillis() + 1_500, millis + " ms");
    }

    @Test
    void aServerThatTricklesIsCutOffByTheBudget() throws Exception {
        long started = System.nanoTime();
        prober.probe(LOOPBACK, services.trickle("SSH-2.0-", 40), null);
        long millis = (System.nanoTime() - started) / 1_000_000;
        assertTrue(millis < 2 * prober.attemptBudgetMillis() + 1_500, millis + " ms");
    }

    @Test
    void hostileBannersEndUpSanitised() throws Exception {
        String hostile = "SSH-2.0-OpenSSH_9.6\u001b[31m\u0007 evil \u001b]0;title\u0007" + "A".repeat(2_000_000) + "\r\n";
        ServiceInfo ssh = prober.probe(LOOPBACK, services.banner(hostile), null).service();
        assertEquals("ssh", ssh.name());
        assertTrue(ssh.banner().length() <= BannerParser.MAX_BANNER_CHARS);
        for (String text : Stream.of(ssh.banner(), ssh.product(), ssh.version(), ssh.extraInfo()).toList()) {
            if (text != null) {
                assertTrue(text.chars().allMatch(c -> c >= 0x20 && c < 0x7F), text);
            }
        }
        ssh.attributes().values().forEach(value -> assertTrue(value.chars().allMatch(c -> c >= 0x20 && c < 0x7F), value));
    }

    @Test
    void nothingListeningIsUnknownOrTheTableName() throws Exception {
        assertEquals("unknown", prober.probe(LOOPBACK, LoopbackServices.closedPort(), null).service().name());
    }

    @Test
    void handshakeFailuresThatProveTls() {
        assertFalse(ServiceProber.answeredInTls(new SSLHandshakeException("Remote host terminated the handshake")));
        SSLHandshakeException eof = new SSLHandshakeException("x");
        eof.initCause(new EOFException());
        assertFalse(ServiceProber.answeredInTls(eof));
        assertTrue(ServiceProber.answeredInTls(new SSLHandshakeException("Received fatal alert: protocol_version")));
        assertTrue(ServiceProber.answeredInTls(new SSLHandshakeException(
                "The server selected protocol version TLS10 is not accepted by client preferences [TLS13, TLS12]")));
    }
}
