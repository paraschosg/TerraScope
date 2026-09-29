package com.terrascope.scan.os;

import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.scan.probe.BannerParser;

import java.util.ArrayList;
import java.util.Collection;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;

/**
 * Guesses the family of an operating system from weak signals and says how weak they are.
 *
 * <p>Every signal adds points to a family and a line to its evidence. The confidence of a family
 * is its points, capped by the strongest kind of evidence it has:
 *
 * <pre>
 *   a service named the system itself (SSH or HTTP banner)     at most 80
 *   a pattern of open ports typical for the family             at most 60
 *   the vendor of the network adapter, or the host name        at most 45
 *   the TTL of a ping reply alone                              at most 30
 * </pre>
 * Families below {@link #LOWEST_REPORTED_CONFIDENCE} are not reported: no guess is better than a
 * guess nobody should rely on. The list is ordered by confidence; when the runner-up is within
 * {@link #AMBIGUITY_MARGIN} points, the evidence of the first guess says so. This never reaches
 * what nmap's fingerprinting can tell; its results are shown instead when they exist.
 */
public final class OsHeuristics {

    public static final String WINDOWS = "Windows";
    public static final String LINUX = "Linux/Unix";
    public static final String APPLE = "Apple";
    public static final String NETWORK_DEVICE = "Network device";
    public static final String PRINTER = "Printer";

    public static final int LOWEST_REPORTED_CONFIDENCE = 15;
    public static final int AMBIGUITY_MARGIN = 10;

    private static final int CAP_SELF_DESCRIBED = 80;
    private static final int CAP_PORT_PATTERN = 60;
    private static final int CAP_VENDOR_OR_NAME = 45;
    private static final int CAP_TTL = 30;

    /**
     * What was observed about one host.
     *
     * @param ttl       TTL of an echo reply as received; -1 when unknown
     * @param openPorts open TCP ports
     * @param services  what service detection found; may hold nulls for ports it did not look at
     * @param macVendor vendor of the network adapter, or null
     */
    public record Evidence(int ttl, Set<Integer> openPorts, Collection<ServiceInfo> services, String macVendor,
                           Collection<String> hostNames) {
    }

    private static final class Score {
        private int points;
        private int cap;
        private final List<String> reasons = new ArrayList<>();

        void add(int morePoints, int capOfThisKind, String reason) {
            points += morePoints;
            cap = Math.max(cap, capOfThisKind);
            reasons.add(reason);
        }

        int confidence() {
            return Math.min(cap, points);
        }
    }

    private OsHeuristics() {
    }

    /** The TTL the sender most likely started with: the next of 32, 64, 128, 255 at or above what arrived. */
    public static int initialTtl(int received) {
        if (received <= 0) {
            return -1;
        }
        if (received <= 32) {
            return 32;
        }
        if (received <= 64) {
            return 64;
        }
        return received <= 128 ? 128 : 255;
    }

    /** Best first; empty when nothing reaches {@link #LOWEST_REPORTED_CONFIDENCE}. */
    public static List<OsGuess> guess(Evidence evidence) {
        Map<String, Score> scores = new LinkedHashMap<>();
        for (String family : List.of(WINDOWS, LINUX, APPLE, NETWORK_DEVICE, PRINTER)) {
            scores.put(family, new Score());
        }
        scoreTtl(evidence.ttl(), scores);
        scorePorts(evidence.openPorts() == null ? Set.of() : evidence.openPorts(), scores);
        if (evidence.services() != null) {
            evidence.services().stream().filter(service -> service != null)
                    .forEach(service -> scoreService(service, scores));
        }
        if (evidence.macVendor() != null) {
            scoreVendor(evidence.macVendor(), scores);
        }
        if (evidence.hostNames() != null) {
            evidence.hostNames().forEach(name -> scoreHostName(name, scores));
        }

        List<Map.Entry<String, Score>> ranked = scores.entrySet().stream()
                .filter(entry -> entry.getValue().confidence() >= LOWEST_REPORTED_CONFIDENCE)
                .sorted(Comparator.comparingInt((Map.Entry<String, Score> entry) -> entry.getValue().confidence())
                        .thenComparingInt(entry -> entry.getValue().points).reversed())
                .toList();
        List<OsGuess> guesses = new ArrayList<>();
        for (Map.Entry<String, Score> entry : ranked) {
            List<String> reasons = new ArrayList<>(entry.getValue().reasons);
            boolean first = guesses.isEmpty();
            if (first && ranked.size() > 1) {
                Map.Entry<String, Score> runnerUp = ranked.get(1);
                if (entry.getValue().confidence() - runnerUp.getValue().confidence() < AMBIGUITY_MARGIN) {
                    reasons.add("Not clear-cut: " + runnerUp.getKey() + " is almost as likely");
                }
            }
            guesses.add(new OsGuess(entry.getKey(), null, entry.getValue().confidence(), "heuristic", reasons));
        }
        return guesses;
    }

    private static void scoreTtl(int ttl, Map<String, Score> scores) {
        switch (initialTtl(ttl)) {
            case 128 -> scores.get(WINDOWS).add(20, CAP_TTL,
                    "Ping reply with TTL " + ttl + " (Windows starts at 128)");
            case 64 -> {
                String reason = "Ping reply with TTL " + ttl + " (Linux, BSD, macOS, iOS and Android start at 64)";
                scores.get(LINUX).add(12, CAP_TTL, reason);
                scores.get(APPLE).add(8, CAP_TTL, reason);
            }
            case 255 -> scores.get(NETWORK_DEVICE).add(15, CAP_TTL,
                    "Ping reply with TTL " + ttl + " (routers, switches and some Unix systems start at 255)");
            default -> {
            }
        }
    }

    private static void scorePorts(Set<Integer> open, Map<String, Score> scores) {
        if (open.contains(135) && open.contains(445)) {
            scores.get(WINDOWS).add(45, CAP_PORT_PATTERN, "Ports 135 (RPC) and 445 (SMB) are open together");
        } else if (open.contains(445) || open.contains(139)) {
            String reason = "A file sharing port is open (Windows, but also Samba on Linux or a NAS)";
            scores.get(WINDOWS).add(15, CAP_PORT_PATTERN, reason);
            scores.get(LINUX).add(8, CAP_PORT_PATTERN, reason);
        }
        if (open.contains(3389)) {
            scores.get(WINDOWS).add(25, CAP_PORT_PATTERN, "Port 3389 (Remote Desktop) is open");
        }
        if (open.contains(5985) || open.contains(5357)) {
            scores.get(WINDOWS).add(15, CAP_PORT_PATTERN, "A Windows management or device port is open (5985, 5357)");
        }
        if (open.contains(22) && !open.contains(135) && !open.contains(3389)) {
            scores.get(LINUX).add(20, CAP_PORT_PATTERN, "Port 22 (SSH) is open and no Windows port is");
        }
        if (open.contains(111) || open.contains(2049)) {
            scores.get(LINUX).add(20, CAP_PORT_PATTERN, "An RPC or NFS port is open (111, 2049)");
        }
        if (open.contains(62078)) {
            scores.get(APPLE).add(45, CAP_PORT_PATTERN, "Port 62078 (iPhone and iPad sync) is open");
        }
        if (open.contains(548) || open.contains(3283)) {
            scores.get(APPLE).add(30, CAP_PORT_PATTERN, "An Apple file sharing or remote desktop port is open (548, 3283)");
        }
        if (open.contains(7000) && open.contains(5000)) {
            scores.get(APPLE).add(20, CAP_PORT_PATTERN, "The AirPlay ports 5000 and 7000 are open");
        }
        if (open.contains(9100) || open.contains(515) || (open.contains(631) && !open.contains(22))) {
            scores.get(PRINTER).add(40, CAP_PORT_PATTERN, "A printing port is open (9100, 515 or 631)");
        }
        boolean webInterface = open.contains(80) || open.contains(443);
        if (open.contains(23) && webInterface && !open.contains(445)) {
            scores.get(NETWORK_DEVICE).add(20, CAP_PORT_PATTERN, "Telnet and a web interface, but no file sharing");
        }
        if (open.contains(53) && webInterface && !open.contains(445) && !open.contains(22)) {
            scores.get(NETWORK_DEVICE).add(25, CAP_PORT_PATTERN, "DNS and a web interface, as on a typical router");
        }
        if (open.contains(8291) || open.contains(7547)) {
            scores.get(NETWORK_DEVICE).add(35, CAP_PORT_PATTERN, "A router management port is open (8291, 7547)");
        }
    }

    private static void scoreService(ServiceInfo service, Map<String, Score> scores) {
        String hint = service.attributes().get(BannerParser.OS_HINT);
        if (hint == null) {
            hint = service.attributes().get("ostype");
        }
        if (hint != null) {
            String lower = hint.toLowerCase(Locale.ROOT);
            String reason = "The " + service.name() + " service describes its system as " + hint;
            if (lower.contains("windows")) {
                scores.get(WINDOWS).add(55, CAP_SELF_DESCRIBED, reason);
            } else if (lower.contains("linux") || lower.contains("unix") || lower.contains("bsd")) {
                scores.get(LINUX).add(55, CAP_SELF_DESCRIBED, reason);
            } else if (lower.contains("cisco") || lower.contains("router")) {
                scores.get(NETWORK_DEVICE).add(55, CAP_SELF_DESCRIBED, reason);
            } else if (lower.contains("mac") || lower.contains("ios") || lower.contains("darwin")) {
                scores.get(APPLE).add(55, CAP_SELF_DESCRIBED, reason);
            }
        }
        String product = service.product() == null ? "" : service.product().toLowerCase(Locale.ROOT);
        if (product.contains("microsoft") || product.contains("iis")) {
            scores.get(WINDOWS).add(40, CAP_SELF_DESCRIBED, "The " + service.name() + " service is " + service.product());
        }
    }

    private static void scoreVendor(String vendor, Map<String, Score> scores) {
        String lower = vendor.toLowerCase(Locale.ROOT);
        String reason = "The network adapter was made by " + vendor;
        if (lower.contains("apple")) {
            scores.get(APPLE).add(35, CAP_VENDOR_OR_NAME, reason);
        } else if (lower.contains("raspberry")) {
            scores.get(LINUX).add(35, CAP_VENDOR_OR_NAME, reason);
        } else if (containsAny(lower, "tp-link", "netgear", "ubiquiti", "mikrotik", "cisco", "zyxel", "d-link", "avm",
                "juniper", "aruba", "zte", "sagemcom")) {
            scores.get(NETWORK_DEVICE).add(30, CAP_VENDOR_OR_NAME, reason);
        } else if (containsAny(lower, "hewlett", "canon", "brother", "epson", "lexmark", "kyocera", "xerox", "ricoh")) {
            scores.get(PRINTER).add(20, CAP_VENDOR_OR_NAME, reason + ", which also makes computers");
        }
    }

    private static void scoreHostName(String name, Map<String, Score> scores) {
        String lower = name.toLowerCase(Locale.ROOT);
        String reason = "It is named " + name;
        if (containsAny(lower, "iphone", "ipad", "macbook", "imac", "-mbp", "appletv")) {
            scores.get(APPLE).add(30, CAP_VENDOR_OR_NAME, reason);
        } else if (lower.startsWith("desktop-") || lower.startsWith("laptop-") || lower.startsWith("win-")) {
            scores.get(WINDOWS).add(30, CAP_VENDOR_OR_NAME, reason + ", the pattern Windows uses by default");
        } else if (containsAny(lower, "raspberrypi", "ubuntu", "debian")) {
            scores.get(LINUX).add(30, CAP_VENDOR_OR_NAME, reason);
        } else if (containsAny(lower, "router", "gateway", "fritz", "openwrt")) {
            scores.get(NETWORK_DEVICE).add(30, CAP_VENDOR_OR_NAME, reason);
        }
    }

    private static boolean containsAny(String text, String... needles) {
        for (String needle : needles) {
            if (text.contains(needle)) {
                return true;
            }
        }
        return false;
    }
}
