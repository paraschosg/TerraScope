package com.terrascope.model.web;

import org.junit.jupiter.api.Test;

import java.net.URI;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ScanScopeTest {

    @Test
    void allowsUrlsOfAnIncludedOrigin() {
        ScanScope scope = ScanScope.ofOrigin("http://example.test");
        assertTrue(scope.allows(URI.create("http://example.test/")));
        assertTrue(scope.allows(URI.create("http://example.test/path?q=1")));
    }

    @Test
    void rejectsADifferentOrigin() {
        ScanScope scope = ScanScope.ofOrigin("http://example.test");
        assertFalse(scope.allows(URI.create("http://other.test/")), "different host is off-scope");
        assertFalse(scope.allows(URI.create("https://example.test/")), "different scheme is a different origin");
        assertFalse(scope.allows(URI.create("http://example.test:8080/")), "different port is a different origin");
    }

    @Test
    void rejectsNonHttpSchemesAndRelativeUris() {
        ScanScope scope = ScanScope.ofOrigin("http://example.test");
        assertFalse(scope.allows(URI.create("ftp://example.test/")));
        assertFalse(scope.allows(URI.create("/relative/path")));
        assertFalse(scope.allows(null));
    }

    @Test
    void excludePatternsRemoveMatchingUrls() {
        ScanScope scope = new ScanScope(List.of("http://example.test"), List.of(),
                List.of("*/logout*", "*/admin/*"), 100, 5);
        assertTrue(scope.allows(URI.create("http://example.test/home")));
        assertFalse(scope.allows(URI.create("http://example.test/logout")));
        assertFalse(scope.allows(URI.create("http://example.test/admin/users")));
    }

    @Test
    void includePatternsRestrictToMatchingUrls() {
        ScanScope scope = new ScanScope(List.of("http://example.test"), List.of("*/app/*"),
                List.of(), 100, 5);
        assertTrue(scope.allows(URI.create("http://example.test/app/page")));
        assertFalse(scope.allows(URI.create("http://example.test/other")));
    }

    @Test
    void normalisesOriginsDroppingDefaultPorts() {
        assertEquals("http://example.test", ScanScope.normalizeOrigin("http://example.test:80/a/b"));
        assertEquals("https://example.test", ScanScope.normalizeOrigin("https://Example.TEST:443"));
        assertEquals("http://example.test:8080", ScanScope.normalizeOrigin("example.test:8080"));
    }

    @Test
    void recognisesLocalAndPrivateHosts() {
        assertTrue(ScanScope.isLocalHost("localhost"));
        assertTrue(ScanScope.isLocalHost("app.localhost"));
        assertTrue(ScanScope.isLocalHost("staging.test"));
        assertTrue(ScanScope.isLocalHost("127.0.0.1"));
        assertTrue(ScanScope.isLocalHost("10.1.2.3"));
        assertTrue(ScanScope.isLocalHost("192.168.0.5"));
        assertTrue(ScanScope.isLocalHost("172.16.4.4"));
        assertTrue(ScanScope.isLocalHost("169.254.1.1"));
        assertTrue(ScanScope.isLocalHost("::1"));
        assertTrue(ScanScope.isLocalHost("fd00::1"));
        assertFalse(ScanScope.isLocalHost("example.com"));
        assertFalse(ScanScope.isLocalHost("8.8.8.8"));
        assertFalse(ScanScope.isLocalHost("172.32.0.1"));
        assertFalse(ScanScope.isLocalHost("fcbank.com"), "a public host beginning with fc is not local");
        assertFalse(ScanScope.isLocalHost("fd-cdn.example.com"));
    }

    @Test
    void reportsNonLocalOrigins() {
        ScanScope local = ScanScope.ofOrigin("http://127.0.0.1:3000");
        assertTrue(local.allLocal());
        assertTrue(local.nonLocalOrigins().isEmpty());

        ScanScope mixed = new ScanScope(List.of("http://127.0.0.1:3000", "https://example.com"),
                List.of(), List.of(), 50, 4);
        assertFalse(mixed.allLocal());
        assertEquals(List.of("https://example.com"), mixed.nonLocalOrigins());
    }
}
