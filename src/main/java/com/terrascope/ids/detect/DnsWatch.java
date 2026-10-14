package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert.Severity;

import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashSet;
import java.util.Map;
import java.util.Set;

/**
 * DNS misuse: names far longer than people use and bursts of random-looking subdomains of one domain
 * (data smuggled out through DNS), and answers to questions nobody asked (spoofing attempts).
 */
public final class DnsWatch implements Watcher {

    public static final long SID_LONG = 9_000_040;
    public static final long SID_RANDOM = 9_000_041;
    public static final long SID_UNSOLICITED = 9_000_042;
    static final int LONG_LABEL = 52;
    static final int LONG_NAME = 150;
    static final int RANDOM_SUBDOMAINS = 60;
    static final long WINDOW_NANOS = 60L * 1_000_000_000L;
    static final long QUESTION_MEMORY_NANOS = 30L * 1_000_000_000L;
    /** Answers in the first moments may belong to questions asked before watching began. */
    static final long WARM_UP_NANOS = 10L * 1_000_000_000L;

    private final Map<String, Long> questions = ArpWatch.bounded(50_000);
    private final Map<String, Deque<Object[]>> subdomains = ArpWatch.bounded(5_000);
    private long firstNanos = -1;

    @Override
    public String id() {
        return "dns-misuse";
    }

    @Override
    public String name() {
        return "DNS tunnelling and spoofing";
    }

    @Override
    public String description() {
        return "Notices name lookups far longer or more random than people make (data smuggled out through DNS), and "
                + "answers to questions nobody asked (attempts to send you to a fake site).";
    }

    @Override
    public void inspect(Packet p, Context context, Sink sink) {
        if (!p.dns || p.dnsQuery == null || p.sourcePort == 5353 || p.destinationPort == 5353
                || p.sourcePort == 5355 || p.destinationPort == 5355) {
            return;
        }
        if (firstNanos < 0) {
            firstNanos = p.timeNanos;
        }
        if (!p.dnsResponse) {
            questions.put(p.source + ">" + p.destination + "#" + p.dnsId, p.timeNanos);
            question(p, sink);
            return;
        }
        Long asked = questions.remove(p.destination + ">" + p.source + "#" + p.dnsId);
        if ((asked == null || p.timeNanos - asked > QUESTION_MEMORY_NANOS) && p.timeNanos - firstNanos > WARM_UP_NANOS) {
            sink.raise(new Finding(id(), SID_UNSOLICITED, p.source + ">" + p.destination,
                    "DNS answer that nobody asked for", "Possible spoofing", Severity.LOW, "DNS", p.source, p.sourcePort,
                    p.destination, p.destinationPort, p.timeNanos,
                    p.source + " answered \"" + p.dnsQuery + "\"" + (p.dnsAnswers.isEmpty() ? "" : " with "
                            + String.join(", ", p.dnsAnswers)) + " (id " + p.dnsId + "), but no matching question was seen.",
                    "A DNS response whose server, client and id match no question of the last 30 seconds.",
                    "One now and then is a late answer. Many, especially for banks or mail, can mean someone is trying to "
                            + "send this computer to fake sites."));
        }
    }

    private void question(Packet p, Sink sink) {
        String name = p.dnsQuery;
        int longest = 0;
        for (String label : name.split("\\.")) {
            longest = Math.max(longest, label.length());
        }
        if (longest > LONG_LABEL || name.length() > LONG_NAME) {
            sink.raise(new Finding(id(), SID_LONG, p.source + ">" + registered(name),
                    "Unusually long DNS name (possible DNS tunnelling)", "Possible data exfiltration", Severity.MEDIUM, "DNS",
                    p.source, p.sourcePort, p.destination, p.destinationPort, p.timeNanos,
                    p.source + " looked up a " + name.length() + "-character name: " + abbreviate(name),
                    "A name longer than " + LONG_NAME + " characters or with a part longer than " + LONG_LABEL + ".",
                    "Some security and CDN services use long names; if you do not recognise " + registered(name)
                            + ", find which program on " + p.source + " asks for it."));
        }
        String domain = registered(name);
        String first = name.length() > domain.length() ? name.substring(0, name.length() - domain.length() - 1) : "";
        if (first.length() < 16 || entropy(first) < 3.5) {
            return;
        }
        String key = p.source + ">" + domain;
        Deque<Object[]> recent = subdomains.computeIfAbsent(key, k -> new ArrayDeque<>());
        recent.add(new Object[]{first, p.timeNanos});
        while (!recent.isEmpty() && p.timeNanos - (long) recent.peekFirst()[1] > WINDOW_NANOS) {
            recent.pollFirst();
        }
        Set<Object> distinct = new HashSet<>();
        recent.forEach(r -> distinct.add(r[0]));
        if (distinct.size() >= RANDOM_SUBDOMAINS) {
            sink.raise(new Finding(id(), SID_RANDOM, key, "Burst of random-looking names under " + domain
                    + " (possible DNS tunnelling)", "Possible data exfiltration", Severity.MEDIUM, "DNS", p.source,
                    p.sourcePort, p.destination, p.destinationPort, p.timeNanos,
                    p.source + " looked up " + distinct.size() + " different random-looking names under " + domain
                            + " within a minute, e.g. " + abbreviate(name),
                    RANDOM_SUBDOMAINS + " or more distinct high-entropy subdomains of one domain in 60 seconds.",
                    "Data can be smuggled out inside DNS names. If you do not recognise " + domain
                            + ", find the program on " + p.source + " that asks for it."));
            recent.clear();
        }
    }

    /** The registered domain, roughly: the last two labels, three for "co.uk"-style suffixes. */
    static String registered(String name) {
        String[] labels = name.split("\\.");
        if (labels.length <= 2) {
            return name;
        }
        boolean shortSecond = labels[labels.length - 2].length() <= 3 && labels[labels.length - 1].length() == 2;
        int keep = shortSecond ? 3 : 2;
        StringBuilder out = new StringBuilder();
        for (int i = labels.length - keep; i < labels.length; i++) {
            if (!out.isEmpty()) {
                out.append('.');
            }
            out.append(labels[i]);
        }
        return out.toString();
    }

    /** Shannon entropy in bits per character. */
    static double entropy(String text) {
        int[] counts = new int[128];
        int n = 0;
        for (char c : text.toCharArray()) {
            if (c < 128) {
                counts[c]++;
                n++;
            }
        }
        double h = 0;
        for (int count : counts) {
            if (count > 0) {
                double p = (double) count / n;
                h -= p * Math.log(p) / Math.log(2);
            }
        }
        return h;
    }

    private static String abbreviate(String name) {
        return name.length() <= 90 ? name : name.substring(0, 60) + "…" + name.substring(name.length() - 25);
    }
}
