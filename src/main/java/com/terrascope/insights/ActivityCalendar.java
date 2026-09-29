package com.terrascope.insights;

import com.terrascope.model.insights.DailyActivity;

import java.time.Instant;
import java.time.LocalDate;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.stream.Stream;

/** Counts what happened on each day of a period, in one time zone. */
final class ActivityCalendar {

    private final ZoneId zone;

    ActivityCalendar(ZoneId zone) {
        this.zone = zone;
    }

    /**
     * One entry per day from {@code firstDay} to {@code lastDay}, oldest first, days on which
     * nothing happened included.
     *
     * @param firstDay null to start with the day of the earliest of the given instants; the
     *                 result is then empty when there are none
     */
    List<DailyActivity> days(LocalDate firstDay, LocalDate lastDay, List<Instant> scans, List<Instant> captures,
                             List<Instant> terminalSessions) {
        Map<LocalDate, Integer> scansPerDay = perDay(scans);
        Map<LocalDate, Integer> capturesPerDay = perDay(captures);
        Map<LocalDate, Integer> terminalsPerDay = perDay(terminalSessions);

        Optional<LocalDate> start = firstDay != null
                ? Optional.of(firstDay)
                : Stream.of(scansPerDay, capturesPerDay, terminalsPerDay)
                        .flatMap(counts -> counts.keySet().stream())
                        .min(LocalDate::compareTo);
        List<DailyActivity> days = new ArrayList<>();
        if (start.isEmpty()) {
            return days;
        }
        for (LocalDate day = start.get(); !day.isAfter(lastDay); day = day.plusDays(1)) {
            days.add(new DailyActivity(day, scansPerDay.getOrDefault(day, 0), capturesPerDay.getOrDefault(day, 0),
                    terminalsPerDay.getOrDefault(day, 0)));
        }
        return days;
    }

    private Map<LocalDate, Integer> perDay(List<Instant> instants) {
        Map<LocalDate, Integer> counts = new HashMap<>();
        for (Instant instant : instants) {
            counts.merge(instant.atZone(zone).toLocalDate(), 1, Integer::sum);
        }
        return counts;
    }
}
