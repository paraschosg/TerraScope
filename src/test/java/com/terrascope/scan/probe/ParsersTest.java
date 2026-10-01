package com.terrascope.scan.probe;

import com.terrascope.model.scan.ServiceInfo;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import java.nio.charset.StandardCharsets;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ParsersTest {

    private static ServiceInfo banner(String text, int port) {
        byte[] b = text.getBytes(StandardCharsets.ISO_8859_1);
        return BannerParser.parse(b, b.length, port);
    }

    private static ServiceInfo http(String text) {
        byte[] b = text.getBytes(StandardCharsets.UTF_8);
        return HttpParser.parse(b, b.length, null);
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5 | OpenSSH             | 9.6p1   | Linux (Ubuntu)",
            "SSH-2.0-OpenSSH_8.4p1 Debian-5+deb11u3   | OpenSSH             | 8.4p1   | Linux (Debian)",
            "SSH-2.0-OpenSSH_for_Windows_9.5          | OpenSSH for Windows | 9.5     | Windows",
            "SSH-2.0-dropbear_2022.83                 | Dropbear            | 2022.83 | Linux (embedded)",
            "SSH-2.0-OpenSSH_9.3 FreeBSD-20230316     | OpenSSH             | 9.3     | FreeBSD",
            "SSH-1.99-Cisco-1.25                      | Cisco               | 1.25    | Cisco IOS",
            "SSH-2.0-ROSSSH                           | ROSSSH              |         | MikroTik RouterOS",
            "SSH-2.0-libssh_0.9.6                     | libssh              | 0.9.6   | "})
    void sshBanners(String line, String product, String version, String osHint) {
        ServiceInfo s = banner(line + "\r\n", 22);
        assertNotNull(s);
        assertEquals("ssh", s.name());
        assertEquals(product, s.product());
        assertEquals(version, s.version());
        assertEquals(osHint, s.attributes().get("os.hint"));
        assertEquals(10, s.confidence());
        assertEquals("banner", s.method());
        assertEquals(line, s.banner());
    }

    @Test
    void sshProtocolAndComment() {
        ServiceInfo s = banner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n", 2222);
        assertEquals("2.0", s.attributes().get("ssh.protocol"));
        assertEquals("protocol 2.0; Ubuntu-3ubuntu13.5", s.extraInfo());
    }

    @Test
    void otherServicesThatSpeakFirst() {
        assertEquals("vsFTPd", banner("220 (vsFTPd 3.0.5)\r\n", 21).product());
        assertEquals("3.0.5", banner("220 (vsFTPd 3.0.5)\r\n", 21).version());
        assertEquals("ftp", banner("220 ProFTPD Server (Debian) [192.0.2.1]\r\n", 2121).name());
        assertEquals("ftp", banner("220-FileZilla Server 1.8.0\r\n220 Please visit https://filezilla-project.org/\r\n", 21).name());
        ServiceInfo smtp = banner("220 mail.spike.test ESMTP Postfix (Ubuntu)\r\n", 25);
        assertEquals("smtp", smtp.name());
        assertEquals("Postfix", smtp.product());
        assertEquals("mail.spike.test", smtp.attributes().get("smtp.hostname"));
        assertEquals("smtp", banner("220 mx.spike.test ESMTP Exim 4.96 Tue, 29 Sep 2026 12:00:00 +0000\r\n", 9999).name(), "the text decides, not the port");
        assertEquals("pop3", banner("+OK Dovecot ready.\r\n", 110).name());
        assertEquals("imap", banner("* OK [CAPABILITY IMAP4rev1] Dovecot ready.\r\n", 143).name());
        assertEquals("protocol 3.8", banner("RFB 003.008\n", 5900).extraInfo());
        assertEquals("redis", banner("-NOAUTH Authentication required.\r\n", 6379).name());
    }

    @Test
    void a220GreetingWithoutAnyHintFallsBackToThePortWithLowerConfidence() {
        ServiceInfo s = banner("220 Welcome\r\n", 21);
        assertEquals("ftp", s.name());
        assertEquals(6, s.confidence());
        assertEquals("smtp", banner("220 Welcome\r\n", 587).name());
        ServiceInfo u = banner("220 Welcome\r\n", 4000);
        assertEquals("unknown", u.name());
        assertTrue(u.confidence() < 6);
    }

    @Test
    void binaryGreetings() {
        byte[] telnet = {(byte) 0xFF, (byte) 0xFD, 0x18, (byte) 0xFF, (byte) 0xFD, 0x20};
        assertEquals("telnet", BannerParser.parse(telnet, telnet.length, 23).name());

        byte[] mysql = new byte[30];
        mysql[0] = 26;
        mysql[4] = 0x0a;
        System.arraycopy("8.0.36".getBytes(StandardCharsets.US_ASCII), 0, mysql, 5, 6);
        ServiceInfo m = BannerParser.parse(mysql, mysql.length, 3306);
        assertEquals("mysql", m.name());
        assertEquals("MySQL", m.product());
        assertEquals("8.0.36", m.version());

        byte[] maria = new byte[40];
        maria[0] = 36;
        maria[4] = 0x0a;
        byte[] v = "5.5.5-10.11.6-MariaDB".getBytes(StandardCharsets.US_ASCII);
        System.arraycopy(v, 0, maria, 5, v.length);
        ServiceInfo md = BannerParser.parse(maria, maria.length, 3306);
        assertEquals("MariaDB", md.product());
        assertEquals("10.11.6-MariaDB", md.version());

        byte[] alert = {0x15, 0x03, 0x01, 0x00, 0x02, 0x02, 0x46};
        ServiceInfo t = BannerParser.parse(alert, alert.length, 8443);
        assertEquals("tls", t.name());
        assertNull(t.tls());
    }

    @Test
    void unknownDataIsNotGuessed() {
        assertNull(banner("hello there\r\n", 1234));
        assertNull(banner("", 22));
        assertNull(BannerParser.parse(new byte[] {1, 2, 3, 4, 5, 6, 7, 8}, 8, 22));
        assertNull(banner("HTTP/1.1 400 Bad Request\r\n\r\n", 80), "HTTP belongs to the HTTP parser");
        assertNull(banner("SSH-banner-without-version\r\n", 22));
    }

    @Test
    void bannersAreSanitisedAndTruncated() {
        byte[] nasty = "SSH-2.0-x\u001b[31m\u0007evil\r\nsecond line".getBytes(StandardCharsets.ISO_8859_1);
        String s = BannerParser.sanitise(nasty, nasty.length);
        assertEquals("SSH-2.0-x.[31m.evil", s);
        byte[] longLine = "A".repeat(5000).getBytes(StandardCharsets.ISO_8859_1);
        assertEquals(BannerParser.MAX_BANNER_CHARS, BannerParser.sanitise(longLine, longLine.length).length());
    }

    @Test
    void httpResponse() {
        ServiceInfo s = http("HTTP/1.1 200 OK\r\nServer: nginx/1.24.0 (Ubuntu)\r\nContent-Type: text/html; charset=utf-8\r\n"
                + "X-Powered-By: PHP/8.2.1\r\n\r\n<!doctype html><html><head>\n<TITLE lang=\"en\">  My \n NAS – Login </TITLE></head><body>x</body></html>");
        assertEquals("http", s.name());
        assertEquals("nginx", s.product());
        assertEquals("1.24.0", s.version());
        assertEquals("Ubuntu", s.extraInfo());
        assertEquals("200", s.attributes().get("http.status"));
        assertEquals("1.1", s.attributes().get("http.version"));
        assertEquals("My NAS – Login", s.attributes().get("http.title"), "UTF-8 title, whitespace collapsed");
        assertEquals("PHP/8.2.1", s.attributes().get("http.powered-by"));
        assertEquals("Linux (Ubuntu)", s.attributes().get("os.hint"));
        assertEquals("HTTP/1.1 200 OK", s.banner());
        assertEquals("http", s.method());
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', value = {
            "Microsoft-IIS/10.0                        | Microsoft-IIS | 10.0   | Windows",
            "Microsoft-HTTPAPI/2.0                     | Microsoft-HTTPAPI | 2.0 | Windows",
            "Apache/2.4.57 (Debian)                    | Apache        | 2.4.57 | Linux (Debian)",
            "Apache/2.4.58 (Win64) OpenSSL/3.1.3       | Apache        | 2.4.58 | Windows",
            "lighttpd/1.4.69                           | lighttpd      | 1.4.69 | ",
            "cloudflare                                | cloudflare    |        | ",
            "GoAhead-Webs                              | GoAhead-Webs  |        | "})
    void serverHeaders(String header, String product, String version, String osHint) {
        ServiceInfo s = http("HTTP/1.0 401 Unauthorized\r\nServer: " + header + "\r\nWWW-Authenticate: Basic realm=\"router\"\r\n\r\n");
        assertEquals(product, s.product());
        assertEquals(version, s.version());
        assertEquals(osHint, s.attributes().get("os.hint"));
        assertEquals("401", s.attributes().get("http.status"));
        assertEquals("Basic realm=\"router\"", s.attributes().get("http.auth"));
    }

    @Test
    void httpEdgeCases() {
        assertNull(http("SSH-2.0-OpenSSH_9.6\r\n"));
        assertNull(http("HTTP"));
        assertNull(http("HTTP/1.1 OK\r\n\r\n"));
        ServiceInfo noServer = http("HTTP/1.1 302 Found\r\nLocation: https://192.0.2.1/login\r\n\r\n");
        assertNull(noServer.product());
        assertEquals("https://192.0.2.1/login", noServer.attributes().get("http.location"));
        ServiceInfo truncated = http("HTTP/1.1 200 OK\r\nServer: x\r\nContent-Le");
        assertEquals("x", truncated.product(), "headers cut off by the read limit are still used");
        ServiceInfo bareLf = http("HTTP/1.0 200 OK\nServer: mini_httpd/1.30\n\n<title>cam</title>");
        assertEquals("mini_httpd", bareLf.product());
        assertEquals("cam", bareLf.attributes().get("http.title"));
        ServiceInfo control = http("HTTP/1.1 200 OK\r\nServer: a\u0007b\r\n\r\n<title>" + "T".repeat(500) + "</title>");
        assertFalse(control.attributes().get("http.server").contains("\u0007"));
        assertEquals(120, control.attributes().get("http.title").length());
    }

    @Test
    void requestIsPlainAndMinimal() {
        String req = new String(HttpParser.request("192.0.2.1:8080"), StandardCharsets.US_ASCII);
        assertTrue(req.startsWith("GET / HTTP/1.1\r\nHost: 192.0.2.1:8080\r\n"));
        assertTrue(req.endsWith("\r\n\r\n"));
        assertTrue(req.contains("Connection: close"));
    }

    @Test
    void probeTable() {
        assertEquals(ProbeTable.Probe.BANNER, ProbeTable.orderFor(22).get(0));
        assertEquals(ProbeTable.Probe.HTTP, ProbeTable.orderFor(8080).get(0));
        assertEquals(ProbeTable.Probe.TLS, ProbeTable.orderFor(443).get(0));
        assertEquals(ProbeTable.DEFAULT_ORDER, ProbeTable.orderFor(31337));
        for (int p : new int[] {22, 80, 443, 31337}) {
            List<ProbeTable.Probe> o = ProbeTable.orderFor(p);
            assertEquals(3, o.size());
            assertEquals(3, o.stream().distinct().count(), "every probe exactly once");
        }
        assertEquals(0, ProbeTable.tlsBannerWaitMillis(443));
        assertTrue(ProbeTable.tlsBannerWaitMillis(993) > ProbeTable.tlsBannerWaitMillis(31337));
    }
}
