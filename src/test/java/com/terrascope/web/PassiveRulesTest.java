package com.terrascope.web;

import com.terrascope.model.web.HttpExchange;
import com.terrascope.model.web.HttpSource;
import com.terrascope.model.web.WebFinding;
import com.terrascope.model.web.WebHeader;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The passive-rule table: each rule fires on a bad response and stays quiet on a good one, and a
 * fully-clean https response yields no findings at all (no false positives).
 */
class PassiveRulesTest {

    private static HttpExchange resp(String url, String contentType, int status, List<WebHeader> headers, String body) {
        List<WebHeader> all = new ArrayList<>(headers);
        all.add(new WebHeader("Content-Type", contentType));
        return new HttpExchange("id", HttpSource.SPIDER, "GET", url, List.of(), "", status, "",
                all, body, contentType, body.length(), Instant.now(), Duration.ofMillis(5), null, "");
    }

    private static HttpExchange resp(String url, String contentType, int status, List<WebHeader> headers, String body,
                                     HttpExchange.TlsDetails tls) {
        List<WebHeader> all = new ArrayList<>(headers);
        all.add(new WebHeader("Content-Type", contentType));
        return new HttpExchange("id", HttpSource.SPIDER, "GET", url, List.of(), "", status, "",
                all, body, contentType, body.length(), Instant.now(), Duration.ofMillis(5), tls, "");
    }

    private static boolean fires(PassiveRule rule, HttpExchange exchange) {
        return !rule.check(exchange).isEmpty();
    }

    private static boolean anyCode(List<WebFinding> findings, String code) {
        return findings.stream().anyMatch(f -> f.code().equals(code));
    }

    @Test
    void securityHeadersFireWhenMissingAndQuietWhenPresent() {
        PassiveRule rule = new SecurityHeadersRule();
        HttpExchange bad = resp("http://a.test/", "text/html", 200, List.of(), "<html></html>");
        assertTrue(fires(rule, bad));
        HttpExchange good = resp("https://a.test/", "text/html; charset=utf-8", 200, List.of(
                new WebHeader("Content-Security-Policy", "default-src 'self'"),
                new WebHeader("X-Content-Type-Options", "nosniff"),
                new WebHeader("X-Frame-Options", "DENY"),
                new WebHeader("Referrer-Policy", "no-referrer"),
                new WebHeader("Permissions-Policy", "geolocation=()"),
                new WebHeader("Strict-Transport-Security", "max-age=31536000")), "<html></html>");
        assertTrue(rule.check(good).isEmpty());
    }

    @Test
    void cookieFlagsFireAndQuiet() {
        PassiveRule rule = new CookieSecurityRule();
        HttpExchange bad = resp("https://a.test/", "text/html", 200,
                List.of(new WebHeader("Set-Cookie", "sid=abc")), "x");
        assertTrue(fires(rule, bad));
        HttpExchange good = resp("https://a.test/", "text/html", 200,
                List.of(new WebHeader("Set-Cookie", "sid=abc; Secure; HttpOnly; SameSite=Lax")), "x");
        assertFalse(fires(rule, good));
    }

    @Test
    void versionDisclosureFiresOnlyWithAVersion() {
        PassiveRule rule = new VersionDisclosureRule();
        assertTrue(fires(rule, resp("http://a.test/", "text/html", 200,
                List.of(new WebHeader("Server", "Apache/2.4.29")), "x")));
        assertFalse(fires(rule, resp("http://a.test/", "text/html", 200,
                List.of(new WebHeader("Server", "Apache")), "x")));
    }

    @Test
    void stackTraceFiresOnErrorDetail() {
        PassiveRule rule = new StackTraceRule();
        assertTrue(fires(rule, resp("http://a.test/x", "text/html", 500, List.of(),
                "java.lang.NullPointerException\n\tat com.foo.Bar.baz(Bar.java:42)")));
        assertFalse(fires(rule, resp("http://a.test/x", "text/html", 200, List.of(), "<html>fine</html>")));
    }

    @Test
    void mixedContentFiresOnHttpResourceOnHttpsPage() {
        PassiveRule rule = new MixedContentRule();
        assertTrue(fires(rule, resp("https://a.test/", "text/html", 200, List.of(),
                "<script src=\"http://cdn.test/x.js\"></script>")));
        assertFalse(fires(rule, resp("https://a.test/", "text/html", 200, List.of(),
                "<script src=\"https://cdn.test/x.js\"></script>")));
    }

    @Test
    void insecureFormFiresOnHttpAction() {
        PassiveRule rule = new InsecureFormRule();
        List<WebFinding> bad = rule.check(resp("http://a.test/login", "text/html", 200, List.of(),
                "<form method=post action=\"http://a.test/login\"><input type=password name=p></form>"));
        assertTrue(anyCode(bad, "form-posts-over-http"));
        assertFalse(fires(rule, resp("https://a.test/login", "text/html", 200, List.of(),
                "<form method=post action=\"https://a.test/login\"><input type=password name=p "
                        + "autocomplete=\"new-password\"></form>")));
    }

    @Test
    void cacheableSensitiveFiresWithoutNoStore() {
        PassiveRule rule = new CacheControlRule();
        assertTrue(fires(rule, resp("https://a.test/acct", "text/html", 200,
                List.of(new WebHeader("Set-Cookie", "sid=abc; Secure; HttpOnly; SameSite=Lax")), "x")));
        assertFalse(fires(rule, resp("https://a.test/acct", "text/html", 200,
                List.of(new WebHeader("Set-Cookie", "sid=abc; Secure; HttpOnly; SameSite=Lax"),
                        new WebHeader("Cache-Control", "no-store")), "x")));
    }

    @Test
    void corsWildcardFires() {
        PassiveRule rule = new CorsRule();
        assertTrue(fires(rule, resp("https://a.test/api", "application/json", 200,
                List.of(new WebHeader("Access-Control-Allow-Origin", "*")), "{}")));
        assertFalse(fires(rule, resp("https://a.test/api", "application/json", 200, List.of(), "{}")));
    }

    @Test
    void internalDisclosureFiresOnPrivateIp() {
        PassiveRule rule = new InternalDisclosureRule();
        assertTrue(fires(rule, resp("https://a.test/", "text/html", 200, List.of(),
                "backend at 10.0.0.5 failed")));
        assertFalse(fires(rule, resp("https://a.test/", "text/html", 200, List.of(), "all good")));
    }

    @Test
    void tlsRuleFiresOnHttpAndBadCertsAndQuietOnGood() {
        PassiveRule rule = new TlsRule();
        assertTrue(anyCode(rule.check(resp("http://a.test/", "text/html", 200, List.of(), "x")), "no-tls"));
        HttpExchange.TlsDetails weak = new HttpExchange.TlsDetails("TLSv1", "X", "CN=a", "CN=ca",
                Instant.now().plusSeconds(10000), false, false, true);
        assertTrue(anyCode(rule.check(resp("https://a.test/", "text/html", 200, List.of(), "x", weak)),
                "weak-tls-version"));
        HttpExchange.TlsDetails selfSigned = new HttpExchange.TlsDetails("TLSv1.3", "X", "CN=a", "CN=a",
                Instant.now().plusSeconds(10000), true, false, false);
        assertTrue(anyCode(rule.check(resp("https://a.test/", "text/html", 200, List.of(), "x", selfSigned)),
                "cert-self-signed"));
        HttpExchange.TlsDetails good = new HttpExchange.TlsDetails("TLSv1.3", "X", "CN=a", "CN=ca",
                Instant.now().plusSeconds(10000), false, false, true);
        assertTrue(rule.check(resp("https://a.test/", "text/html; charset=utf-8", 200, List.of(), "x", good))
                .isEmpty());
    }

    @Test
    void charsetFiresWhenMissing() {
        PassiveRule rule = new CharsetRule();
        assertTrue(fires(rule, resp("https://a.test/", "text/html", 200, List.of(), "x")));
        assertFalse(fires(rule, resp("https://a.test/", "text/html; charset=utf-8", 200, List.of(), "x")));
    }

    @Test
    void aFullyCleanHttpsResponseYieldsNoFindings() {
        HttpExchange.TlsDetails good = new HttpExchange.TlsDetails("TLSv1.3", "TLS_AES_128_GCM_SHA256",
                "CN=a.test", "CN=Real CA", Instant.now().plusSeconds(1_000_000), false, false, true);
        HttpExchange clean = resp("https://a.test/", "text/html; charset=utf-8", 200, List.of(
                new WebHeader("Content-Security-Policy", "default-src 'self'"),
                new WebHeader("X-Content-Type-Options", "nosniff"),
                new WebHeader("X-Frame-Options", "DENY"),
                new WebHeader("Referrer-Policy", "no-referrer"),
                new WebHeader("Permissions-Policy", "geolocation=()"),
                new WebHeader("Strict-Transport-Security", "max-age=31536000"),
                new WebHeader("Cache-Control", "no-store"),
                new WebHeader("Set-Cookie", "sid=abc; Secure; HttpOnly; SameSite=Lax"),
                new WebHeader("Server", "nginx")),
                "<html><body><form method=post action=\"https://a.test/x\">"
                        + "<input type=password name=p autocomplete=\"new-password\"></form>"
                        + "<script src=\"https://a.test/app.js\"></script></body></html>", good);
        List<WebFinding> findings = PassiveRules.runAll(clean);
        assertTrue(findings.isEmpty(), "clean app should yield no findings but got: " + findings);
    }
}
