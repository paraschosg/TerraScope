package com.terrascope.model.insights;

import java.time.LocalDate;

/** What happened on one day (local time zone). */
public record DailyActivity(LocalDate day, int scans, int captures, int terminalSessions) {

    public int total() {
        return scans + captures + terminalSessions;
    }
}
