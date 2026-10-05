package com.terrascope.demo;

import com.terrascope.core.AppContext;
import com.terrascope.model.web.ScanScope;
import com.terrascope.model.web.SpiderProgress;
import com.terrascope.service.SpiderJob;
import com.terrascope.service.WebReviewListener;
import com.terrascope.service.WebReviewService;
import org.junit.jupiter.api.Test;

import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SampleWebReviewServiceTest {

    @Test
    void demoHasBelievableFindingsAndTree() {
        try (AppContext ctx = SampleServices.context(SampleTime.startingAt(SampleTime.REFERENCE), true)) {
            WebReviewService web = ctx.webReviews();
            assertTrue(web.availability().available());
            assertFalse(web.findings().isEmpty(), "demo should show findings");
            assertFalse(web.exchanges().isEmpty(), "demo should show exchanges");
            assertTrue(web.siteTree().size() > 1, "demo should show a site tree");
            assertTrue(web.findings().stream().anyMatch(f -> f.code().equals("form-posts-over-http")),
                    "demo login form over http should be flagged");
        }
    }

    @Test
    void demoSpiderStreamsAndCompletes() throws Exception {
        try (AppContext ctx = SampleServices.context(SampleTime.startingAt(SampleTime.REFERENCE), true)) {
            WebReviewService web = ctx.webReviews();
            int[] exchanges = {0};
            SpiderJob job = web.spider(ScanScope.ofOrigin(SampleWebReviewService.SAMPLE_ORIGIN),
                    com.terrascope.model.web.SpiderOptions.defaults(), true, new WebReviewListener() {
                        @Override
                        public void onExchange(com.terrascope.model.web.HttpExchange e) {
                            exchanges[0]++;
                        }
                    });
            SpiderProgress end = job.result().get(10, TimeUnit.SECONDS);
            assertTrue(end.fetched() > 0);
            assertTrue(exchanges[0] > 0, "listener received exchanges");
        }
    }
}
