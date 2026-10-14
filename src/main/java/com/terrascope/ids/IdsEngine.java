package com.terrascope.ids;

import com.terrascope.ids.detect.Watcher;
import com.terrascope.ids.packet.Decoder;
import com.terrascope.ids.packet.Packet;
import com.terrascope.ids.rules.FlowTable;
import com.terrascope.ids.rules.Inspection;
import com.terrascope.ids.rules.Rule;
import com.terrascope.ids.rules.RuleIndex;
import com.terrascope.ids.rules.RuleMatcher;
import com.terrascope.ids.rules.Thresholds;
import com.terrascope.model.ids.IdsAlert;

import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.function.Consumer;
import java.util.function.LongPredicate;
import java.util.function.Predicate;
import java.util.function.Supplier;

/**
 * Inspects packets one by one: decodes them, tracks flows, runs the candidate rules from the
 * {@link RuleIndex} and every enabled {@link Watcher}, applies thresholds and mutes, and folds
 * repeats of an alert (same rule or detector, same endpoints) into one, counted. New alerts are
 * handed out at once; changed ones by {@link #flush()} (about once a second), so a noisy rule cannot
 * flood the screen. Not thread-safe: one thread feeds it.
 */
public final class IdsEngine {

    static final int MAX_ALERTS = 10_000;
    static final int EVIDENCE_BEFORE = 48;
    static final int EVIDENCE_AFTER = 160;

    private final Supplier<RuleIndex> rules;
    private final List<Watcher> watchers;
    private final Predicate<String> watcherEnabled;
    private final LongPredicate muted;
    private final Supplier<Watcher.Context> context;
    private final Consumer<IdsAlert> onAlert;
    private final FlowTable flows = new FlowTable();
    private final Thresholds thresholds = new Thresholds();
    private final Map<String, IdsAlert> alerts = new LinkedHashMap<>();
    private final Set<String> changed = new LinkedHashSet<>();
    private long packets;
    private long bytes;

    /**
     * @param rules   the current rules; read per packet, so a change applies at once
     * @param onAlert called with each new alert and, from {@link #flush()}, each changed one
     */
    public IdsEngine(Supplier<RuleIndex> rules, List<Watcher> watchers, Predicate<String> watcherEnabled,
                     LongPredicate muted, Supplier<Watcher.Context> context, Consumer<IdsAlert> onAlert) {
        this.rules = rules;
        this.watchers = List.copyOf(watchers);
        this.watcherEnabled = watcherEnabled;
        this.muted = muted;
        this.context = context;
        this.onAlert = onAlert;
    }

    public void inspect(byte[] frame, long timeNanos, Decoder.Link link) {
        packets++;
        bytes += frame.length;
        Packet p = Decoder.decode(frame, timeNanos, link);
        FlowTable.Position position = flows.track(p);
        Inspection in = new Inspection(p, position);
        RuleIndex index = rules.get();
        for (Rule rule : index.candidates(in)) {
            in.evidenceReset();
            if (!RuleMatcher.matches(rule, in) || rule.noalert() || muted.test(rule.sid())
                    || !thresholds.allow(rule, p.source, p.destination, timeNanos)) {
                continue;
            }
            raise(ruleAlert(rule, in));
        }
        Watcher.Context now = context.get();
        for (Watcher watcher : watchers) {
            if (watcherEnabled.test(watcher.id())) {
                watcher.inspect(p, now, finding -> {
                    if (!muted.test(finding.sid())) {
                        raise(detectorAlert(finding));
                    }
                });
            }
        }
    }

    private IdsAlert ruleAlert(Rule rule, Inspection in) {
        Packet p = in.packet();
        Instant at = instant(p.timeNanos);
        String key = "rule:" + rule.setId() + ":" + rule.sid() + "|" + p.source + "|" + p.destination;
        return new IdsAlert(key, IdsAlert.Origin.RULE, rule.sid(), rule.msg(), rule.category(),
                IdsAlert.Severity.ofPriority(rule.priority()), p.protocolName(), p.source, p.sourcePort, p.destination,
                p.destinationPort, at, at, 1, evidence(in), rule.text(), "");
    }

    private static IdsAlert detectorAlert(Watcher.Finding f) {
        Instant at = instant(f.timeNanos());
        return new IdsAlert("detector:" + f.sid() + "|" + f.key(), IdsAlert.Origin.DETECTOR, f.sid(), f.signature(),
                f.category(), f.severity(), f.protocol(), f.source(), f.sourcePort(), f.destination(), f.destinationPort(),
                at, at, 1, Redaction.mask(f.evidence()), f.how(), f.advice());
    }

    private void raise(IdsAlert alert) {
        IdsAlert known = alerts.get(alert.key());
        if (known == null) {
            if (alerts.size() >= MAX_ALERTS) {
                String oldest = alerts.keySet().iterator().next();
                alerts.remove(oldest);
                changed.remove(oldest);
            }
            alerts.put(alert.key(), alert);
            onAlert.accept(alert);
        } else {
            alerts.put(alert.key(), known.again(alert.lastSeen(), alert.evidence()));
            changed.add(alert.key());
        }
    }

    /** Hands out the alerts that changed since the last flush. */
    public void flush() {
        for (String key : changed) {
            IdsAlert alert = alerts.get(key);
            if (alert != null) {
                onAlert.accept(alert);
            }
        }
        changed.clear();
    }

    /** Every alert, newest first. */
    public List<IdsAlert> alerts() {
        List<IdsAlert> list = new ArrayList<>(alerts.values());
        list.sort(Comparator.comparing(IdsAlert::lastSeen).reversed());
        return list;
    }

    public long packets() {
        return packets;
    }

    public long bytes() {
        return bytes;
    }

    public int alertCount() {
        return alerts.size();
    }

    /** Readable text around the first content match (whole lines, so no secret is cut in half), masked. */
    private static String evidence(Inspection in) {
        byte[] data = in.evidenceBuffer() == null ? in.packet().payload() : in.buffer(in.evidenceBuffer());
        if (data == null || data.length == 0) {
            return "";
        }
        int at = Math.max(0, in.evidenceAt());
        int from = Math.max(0, at - EVIDENCE_BEFORE);
        int limit = Math.max(0, from - 200);
        while (from > limit && data[from - 1] != '\n') {
            from--;
        }
        int to = Math.min(data.length, at + EVIDENCE_AFTER);
        return Redaction.mask(Redaction.readable(data, from, to)).strip();
    }

    static Instant instant(long nanos) {
        return Instant.ofEpochSecond(Math.floorDiv(nanos, 1_000_000_000L), Math.floorMod(nanos, 1_000_000_000L));
    }
}
