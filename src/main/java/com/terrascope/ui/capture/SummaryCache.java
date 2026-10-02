package com.terrascope.ui.capture;

import com.terrascope.model.capture.PacketSummary;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.function.IntFunction;

/**
 * The summaries of the rows the table showed last, so that the seven cells and the row of one
 * packet build its summary once. Least recently used rows leave first. Use on the JavaFX thread.
 */
final class SummaryCache {

    private final IntFunction<PacketSummary> source;
    private final Map<Integer, PacketSummary> rows;

    SummaryCache(IntFunction<PacketSummary> source, int capacity) {
        this.source = source;
        this.rows = new LinkedHashMap<>(capacity * 2, 0.75f, true) {
            @Override
            protected boolean removeEldestEntry(Map.Entry<Integer, PacketSummary> eldest) {
                return size() > capacity;
            }
        };
    }

    PacketSummary get(int row) {
        PacketSummary summary = rows.get(row);
        if (summary == null) {
            summary = source.apply(row);
            rows.put(row, summary);
        }
        return summary;
    }

    int cached() {
        return rows.size();
    }
}
