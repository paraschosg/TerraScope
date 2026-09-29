package com.terrascope.service;

import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.Period;

import java.util.List;

/**
 * What the current account has learned. Thread-safe. Methods read storage and belong off the
 * JavaFX thread. Everything is empty while nobody is signed in.
 */
public interface InsightsService {

    InsightsSummary summary(Period period);

    /** Newest first. */
    List<ActivityEntry> recentActivity(int limit);
}
