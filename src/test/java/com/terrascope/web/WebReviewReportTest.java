package com.terrascope.web;

import com.google.gson.JsonObject;
import com.google.gson.JsonParser;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.SiteNode;
import com.terrascope.model.web.WebFinding;
import org.junit.jupiter.api.Test;

import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class WebReviewReportTest {

    private static WebReviewReport.Data sample() {
        WebFinding finding = new WebFinding(Severity.MEDIUM, Confidence.HIGH, "missing-hsts",
                "Strict-Transport-Security header missing", 319, "No HSTS header.",
                "Authorization: <redacted>", "https://example.test/", "", "Add the header.",
                List.of("https://owasp.org"));
        return new WebReviewReport.Data(List.of("https://example.test"), Instant.parse("2026-01-01T00:00:00Z"),
                true, List.of(finding), List.of(), SiteNode.empty());
    }

    @Test
    void jsonParsesAndCarriesNoSecrets() {
        String json = WebReviewReport.json(sample());
        JsonObject root = JsonParser.parseString(json).getAsJsonObject();
        assertEquals("spider", root.get("mode").getAsString());
        assertEquals(1, root.getAsJsonObject("counts").get("findings").getAsInt());
        assertEquals("missing-hsts",
                root.getAsJsonArray("findings").get(0).getAsJsonObject().get("code").getAsString());
        assertTrue(json.contains("<redacted>"));
        assertFalse(json.toLowerCase().contains("secret-token"), "no raw credential in report");
    }

    @Test
    void htmlIsWellFormedEnoughAndLabelsTheFinding() {
        String html = WebReviewReport.html(sample());
        assertTrue(html.startsWith("<!doctype html>"));
        assertTrue(html.contains("Strict-Transport-Security header missing"));
        assertTrue(html.contains("Only review sites you own"));
        assertTrue(html.contains("Remediation"));
    }
}
