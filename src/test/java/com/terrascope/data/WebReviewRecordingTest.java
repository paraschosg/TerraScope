package com.terrascope.data;

import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.WebReviewFinished;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.scan.Severity;
import com.terrascope.model.web.Confidence;
import com.terrascope.model.web.WebFinding;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

/** Recording of passive web reviews: what is kept, the switch, delete, and redacted evidence. */
class WebReviewRecordingTest {

    @TempDir
    Path home;

    private TestModule data;

    @BeforeEach
    void open() {
        data = TestModule.open(home);
    }

    @AfterEach
    void close() {
        data.close();
    }

    private WebReviewFinished review(Instant at) {
        WebFinding f1 = new WebFinding(Severity.HIGH, Confidence.HIGH, "form-posts-over-http",
                "Login form submits over http", 319, "desc", "POST http://a.test/login",
                "http://a.test/login", "", "Use https.", List.of());
        WebFinding f2 = new WebFinding(Severity.MEDIUM, Confidence.HIGH, "missing-csp",
                "Content-Security-Policy header missing", 693, "desc",
                "Authorization: <redacted>", "http://a.test/", "", "Add CSP.", List.of());
        return new WebReviewFinished("job-1", List.of("http://a.test"), true, 5, List.of(f1, f2), at);
    }

    @Test
    void aReviewIsStoredWithFindingsAndActivity() throws Exception {
        data.registerAndSignIn("alex");
        data.forgetEvents();
        Instant at = data.clock().instant();
        data.publish(review(at));

        long user = data.userId();
        assertEquals(1, data.rows("web_reviews", user));
        assertEquals(2, data.rows("web_findings", user));
        assertEquals(List.of("form-posts-over-http", "missing-csp"),
                data.column("SELECT code FROM web_findings WHERE user_id = ? ORDER BY code DESC", user));
        assertTrue(data.changedKinds().contains(RecordKind.WEB_REVIEWS));

        // evidence stored is already redacted; no raw credential kept
        List<String> evidence = data.column("SELECT evidence FROM web_findings WHERE user_id = ? ORDER BY code", user);
        assertTrue(evidence.stream().anyMatch(e -> e.contains("<redacted>")));

        List<ActivityEntry> activity = data.insights().recentActivity(10);
        assertTrue(activity.stream().anyMatch(e -> e.kind() == ActivityKind.WEB_REVIEW),
                "a web review line is in the activity log");
    }

    @Test
    void theSwitchOffKeepsNothing() throws Exception {
        data.registerAndSignIn("alex");
        data.change(b -> b.recordWebScans(false));
        data.forgetEvents();
        data.publish(review(data.clock().instant()));
        assertEquals(0, data.rows("web_reviews", data.userId()));
        assertEquals(0, data.rows("web_findings", data.userId()));
    }

    @Test
    void deleteRemovesReviews() throws Exception {
        data.registerAndSignIn("alex");
        data.publish(review(data.clock().instant()));
        assertEquals(1, data.rows("web_reviews", data.userId()));

        data.accounts().deleteRecordedData(TestModule.password());
        data.settle();
        assertEquals(0, data.rows("web_reviews", data.userId()));
        assertEquals(0, data.rows("web_findings", data.userId()));
    }

    @Test
    void theSchemaIsCurrent() {
        assertEquals(4, Migrations.latestVersion());
        assertFalse(data.column("SELECT name FROM sqlite_master WHERE name = 'web_reviews'").isEmpty());
    }
}
