package com.terrascope.ids.rules;

import com.terrascope.ids.packet.Packet;

import java.util.ArrayList;
import java.util.BitSet;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;

/**
 * The rules in use, arranged for speed: each rule with a content is filed under its fast pattern
 * (the one marked {@code fast_pattern}, else the longest positive content) in a {@link PatternSet}
 * per buffer, so one pass per buffer finds the few rules worth checking; rules without a positive
 * content are checked on every packet of their protocol. Immutable once built; one engine thread
 * uses it.
 */
public final class RuleIndex {

    private final List<Rule> rules;
    private final Map<Buffer, PatternSet> patterns = new EnumMap<>(Buffer.class);
    private final Map<Rule.Protocol, List<Integer>> always = new EnumMap<>(Rule.Protocol.class);

    public RuleIndex(List<Rule> rules) {
        this.rules = List.copyOf(rules);
        for (int id = 0; id < this.rules.size(); id++) {
            Rule rule = this.rules.get(id);
            Match.Content fast = fastPattern(rule);
            if (fast == null) {
                always.computeIfAbsent(rule.protocol(), p -> new ArrayList<>()).add(id);
            } else {
                patterns.computeIfAbsent(fast.buffer(), b -> new PatternSet()).add(fast.pattern(), id);
            }
        }
        patterns.values().forEach(PatternSet::build);
    }

    public int size() {
        return rules.size();
    }

    public List<Rule> rules() {
        return rules;
    }

    /** Rules worth a full check for this packet, in load order. */
    public List<Rule> candidates(Inspection in) {
        BitSet found = new BitSet(rules.size());
        for (Map.Entry<Buffer, PatternSet> entry : patterns.entrySet()) {
            byte[] data = in.buffer(entry.getKey());
            if (data != null && data.length > 0) {
                entry.getValue().scan(data, found);
            }
        }
        Packet p = in.packet;
        for (Map.Entry<Rule.Protocol, List<Integer>> entry : always.entrySet()) {
            if (RuleMatcher.protocol(entry.getKey(), p)) {
                for (int id : entry.getValue()) {
                    found.set(id);
                }
            }
        }
        List<Rule> out = new ArrayList<>(found.cardinality());
        for (int id = found.nextSetBit(0); id >= 0; id = found.nextSetBit(id + 1)) {
            out.add(rules.get(id));
        }
        return out;
    }

    static Match.Content fastPattern(Rule rule) {
        Match.Content best = null;
        for (Match m : rule.matches()) {
            if (m instanceof Match.Content c && !c.negated()) {
                if (c.fastPattern()) {
                    return c;
                }
                if (best == null || c.pattern().length > best.pattern().length) {
                    best = c;
                }
            }
        }
        return best;
    }
}
