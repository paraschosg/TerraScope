package com.terrascope.ids.rules;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.LinkedHashMap;
import java.util.Map;

/**
 * Suricata's {@code threshold} and {@code detection_filter}, per rule and tracked address:
 * <ul>
 *   <li>limit: alert on the first {@code count} matches in each window of {@code seconds};</li>
 *   <li>threshold: alert on every {@code count}-th match in the window;</li>
 *   <li>both: alert once per window, once {@code count} matches were seen;</li>
 *   <li>filter ({@code detection_filter}): alert on every match after the first {@code count}.</li>
 * </ul>
 * Bounded memory. Not thread-safe: the engine thread owns it.
 */
public final class Thresholds {

    private static final int MAX_TRACKED = 100_000;

    private final Map<String, Deque<Long>> seen = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Deque<Long>> eldest) {
            return size() > MAX_TRACKED;
        }
    };
    private final Map<String, Long> windowStart = new LinkedHashMap<>(1024, 0.75f, true) {
        @Override
        protected boolean removeEldestEntry(Map.Entry<String, Long> eldest) {
            return size() > MAX_TRACKED;
        }
    };

    /** Whether this match should alert. Rules without a threshold always do. */
    public boolean allow(Rule rule, String source, String destination, long nanos) {
        Rule.Threshold t = rule.threshold();
        if (t == null) {
            return true;
        }
        String key = rule.setId() + ":" + rule.sid() + ":" + (t.bySource() ? source : destination);
        long window = t.seconds() * 1_000_000_000L;
        return switch (t.type()) {
            case "limit" -> {
                Long start = windowStart.get(key);
                Deque<Long> times = seen.computeIfAbsent(key, k -> new ArrayDeque<>());
                if (start == null || nanos - start >= window) {
                    windowStart.put(key, nanos);
                    times.clear();
                }
                times.add(nanos);
                yield times.size() <= t.count();
            }
            case "threshold" -> {
                Deque<Long> times = recent(key, nanos, window);
                if (times.size() >= t.count()) {
                    times.clear();
                    yield true;
                }
                yield false;
            }
            case "both" -> {
                Deque<Long> times = recent(key, nanos, window);
                Long alerted = windowStart.get(key);
                if (times.size() >= t.count() && (alerted == null || nanos - alerted >= window)) {
                    windowStart.put(key, nanos);
                    yield true;
                }
                yield false;
            }
            default -> recent(key, nanos, window).size() > t.count();
        };
    }

    private Deque<Long> recent(String key, long nanos, long window) {
        Deque<Long> times = seen.computeIfAbsent(key, k -> new ArrayDeque<>());
        times.add(nanos);
        while (!times.isEmpty() && nanos - times.peekFirst() >= window) {
            times.pollFirst();
        }
        return times;
    }
}
