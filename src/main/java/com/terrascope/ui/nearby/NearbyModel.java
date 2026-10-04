package com.terrascope.ui.nearby;

import com.terrascope.model.wifi.WifiAccessPoint;
import com.terrascope.model.wifi.WifiBand;
import com.terrascope.model.wifi.WifiNetwork;
import com.terrascope.model.wifi.WifiSurvey;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

/**
 * What the Nearby networks screen knows: the networks of the latest survey plus those heard in
 * this session's earlier surveys within {@link #FORGET_AFTER}, each with when it was last heard;
 * and the rows of the table, sorted, with the radios of expanded networks under them. Pure and
 * not thread-safe: used on the JavaFX thread.
 */
final class NearbyModel {

    /** A network not heard for this long leaves the list. */
    static final Duration FORGET_AFTER = Duration.ofMinutes(10);

    /** Columns the table sorts by. */
    enum SortKey { NETWORK, SECURITY, SIGNAL, BAND, CHANNEL, ACCESS_POINTS, VENDOR, LAST_SEEN }

    /** A network with when it was last heard. */
    record Entry(WifiNetwork network, Instant lastSeen, boolean heardNow) {

        String id() {
            return network.id();
        }
    }

    /** One row of the table: a network, or one of its radios under it. */
    sealed interface Row permits NetworkRow, RadioRow {
        Entry entry();
    }

    record NetworkRow(Entry entry, boolean expanded) implements Row {
    }

    record RadioRow(Entry entry, WifiAccessPoint accessPoint, boolean last) implements Row {
    }

    private final Map<String, Entry> entries = new LinkedHashMap<>();
    private WifiSurvey latest;

    /** Takes a survey in; networks it did not hear stay with their last-seen time until forgotten. */
    void accept(WifiSurvey survey) {
        latest = survey;
        Instant at = survey.takenAt();
        Map<String, Entry> next = new LinkedHashMap<>();
        for (WifiNetwork network : survey.networks()) {
            next.put(network.id(), new Entry(network, at, true));
        }
        for (Entry old : entries.values()) {
            if (!next.containsKey(old.id()) && !old.lastSeen().isBefore(at.minus(FORGET_AFTER))) {
                next.put(old.id(), new Entry(old.network(), old.lastSeen(), false));
            }
        }
        entries.clear();
        entries.putAll(next);
    }

    Optional<WifiSurvey> latest() {
        return Optional.ofNullable(latest);
    }

    List<Entry> entries() {
        return List.copyOf(entries.values());
    }

    /** The networks heard in the latest survey. */
    List<WifiNetwork> heardNow() {
        return entries.values().stream().filter(Entry::heardNow).map(Entry::network).toList();
    }

    Optional<Entry> entry(String id) {
        return Optional.ofNullable(id == null ? null : entries.get(id));
    }

    boolean isEmpty() {
        return entries.isEmpty();
    }

    /**
     * The table rows: networks in the order of {@code key}, each expanded one followed by its
     * radios, strongest first.
     */
    List<Row> rows(SortKey key, boolean ascending, Set<String> expanded) {
        Comparator<Entry> order = comparator(key);
        if (!ascending) {
            order = order.reversed();
        }
        order = order.thenComparing(e -> e.network().displayName().toLowerCase(Locale.ROOT))
                .thenComparing(Entry::id);
        List<Row> rows = new ArrayList<>();
        for (Entry entry : entries.values().stream().sorted(order).toList()) {
            boolean open = expanded.contains(entry.id());
            rows.add(new NetworkRow(entry, open));
            if (open) {
                List<WifiAccessPoint> aps = entry.network().accessPoints();
                for (int i = 0; i < aps.size(); i++) {
                    rows.add(new RadioRow(entry, aps.get(i), i == aps.size() - 1));
                }
            }
        }
        return rows;
    }

    /** The natural order of a column; the table reverses it for descending. */
    static Comparator<Entry> comparator(SortKey key) {
        return switch (key) {
            case NETWORK -> Comparator.comparing((Entry e) -> e.network().hidden())
                    .thenComparing(e -> e.network().displayName().toLowerCase(Locale.ROOT));
            case SECURITY -> Comparator.comparingInt(e -> e.network().security().ordinal());
            case SIGNAL -> Comparator.comparingInt(e -> e.network().strongest().signalDbm());
            case BAND -> Comparator.comparingInt(e -> bandOrder(e.network()));
            case CHANNEL -> Comparator.comparingInt((Entry e) -> e.network().strongest().band().ordinal())
                    .thenComparingInt(e -> e.network().strongest().channel());
            case ACCESS_POINTS -> Comparator.comparingInt(e -> e.network().accessPoints().size());
            case VENDOR -> Comparator.comparing(e -> NearbyWords.vendor(e.network()).toLowerCase(Locale.ROOT));
            case LAST_SEEN -> Comparator.comparing(Entry::lastSeen);
        };
    }

    private static int bandOrder(WifiNetwork network) {
        int order = 0;
        for (WifiBand band : network.bands()) {
            order = order * 4 + band.ordinal() + 1;
        }
        return order;
    }
}
