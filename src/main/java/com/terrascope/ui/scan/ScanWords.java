package com.terrascope.ui.scan;

import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortChange;
import com.terrascope.model.scan.PortGroup;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanProgress;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ServiceInfo;
import com.terrascope.model.scan.Severity;
import com.terrascope.ui.kit.Chip;
import com.terrascope.ui.kit.Formats;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The words of the scanner screen (DESIGN §F3, §J): the honest plan sentence, progress readings,
 * summaries and the small phrases of the detail tabs. Pure functions, thread-safe.
 */
final class ScanWords {

    static final String EMPTY_TARGET = "Type the addresses to scan: one address, a range like 192.168.1.10-20, "
            + "or a network like 192.168.1.0/24.";
    static final String FIX_FIELD = "Fix the marked field to see what the scan will do.";
    static final String READY_HEADLINE = "Ready to scan";
    static final String READY_BODY = "Your network is filled in as the target. Start the scan to see which devices answer.";
    static final String READY_BODY_NO_TARGET = "Type the addresses of your network as the target. Start the scan to "
            + "see which devices answer.";

    private static final Pattern TOP = Pattern.compile("top\\s*(\\d+)", Pattern.CASE_INSENSITIVE);

    private ScanWords() {
    }

    // Plan -----------------------------------------------------------------------------------------

    /**
     * "Standard checks the 1 000 most common ports on each device that answers among 254 addresses,
     * and identifies what runs on them. Up to about 4 min."
     */
    static String planSentence(ScanProfile profile, ScanRequest request, ScanPlan plan) {
        String who = profile == null || ScanProfile.CUSTOM.equals(profile.id()) ? "This scan" : profile.name();
        String addresses = Formats.plural(plan.hostCount(), "address", "addresses");
        StringBuilder out = new StringBuilder();
        if (!request.scanPorts()) {
            out.append(who).append(request.discoverHosts() ? " looks for devices that answer among " : " lists ")
                    .append(addresses).append(". No ports are scanned.");
        } else {
            out.append(who).append(" checks ").append(portsPhrase(request.ports(), plan.portCount()));
            if (plan.hostCount() == 1) {
                out.append(" on one address");
            } else if (request.discoverHosts()) {
                out.append(" on each device that answers among ").append(addresses);
            } else {
                out.append(" on every one of ").append(addresses).append(", without looking for devices first");
            }
            boolean services = request.detectServices();
            if (services && request.detectOs()) {
                out.append(", identifies what runs on them and guesses the operating system");
            } else if (services) {
                out.append(", and identifies what runs on them");
            } else if (request.detectOs()) {
                out.append(", and guesses the operating system");
            }
            out.append('.');
        }
        out.append(' ').append(durationSentence(plan.estimatedDuration()));
        return out.toString();
    }

    /** "the 1 000 most common ports", "every port", "3 ports". */
    static String portsPhrase(String spec, int count) {
        Matcher top = TOP.matcher(spec == null ? "" : spec.strip());
        if (top.matches()) {
            return "the " + Formats.count(count > 0 ? count : Long.parseLong(top.group(1))) + " most common ports";
        }
        if (count >= 65_535) {
            return "every port";
        }
        return Formats.plural(count, "port", "ports");
    }

    static String durationSentence(Duration estimate) {
        if (estimate == null) {
            return "How long it takes cannot be estimated.";
        }
        if (estimate.toSeconds() < 60) {
            return "Less than a minute.";
        }
        return "Up to " + Formats.estimate(estimate) + ".";
    }

    /** "Scan 203.0.113.10" or "Scan 3 public addresses". */
    static String publicConfirmLabel(List<String> targets) {
        return targets.size() == 1 ? "Scan " + targets.getFirst() : "Scan " + targets.size() + " public addresses";
    }

    /** The text of the public-target dialog (DESIGN §J). */
    static String publicConfirmText(List<String> targets) {
        if (targets.size() == 1) {
            return targets.getFirst() + " is on the public internet, not on your local network. Continue only if this "
                    + "address is yours or you have permission to test it.";
        }
        List<String> named = targets.subList(0, Math.min(5, targets.size()));
        String list = String.join(", ", named) + (targets.size() > named.size()
                ? " and " + (targets.size() - named.size()) + " more" : "");
        return list + " are on the public internet, not on your local network. Continue only if these addresses are "
                + "yours or you have permission to test them.";
    }

    // Progress -------------------------------------------------------------------------------------

    /** "142 of 254 addresses", "1 200 of 6 000 port checks", "46 %". */
    static String progressCount(ScanProgress progress) {
        if (progress.probesTotal() <= 0) {
            return switch (progress.phase()) {
                case PREPARING -> "Preparing";
                case FINISHING -> "Finishing";
                default -> Formats.percent(progress.fraction()) + " done";
            };
        }
        String noun = switch (progress.phase()) {
            case DISCOVERING -> "addresses";
            case SCANNING_PORTS -> "port checks";
            case DETECTING_SERVICES -> "open ports";
            default -> "steps";
        };
        return Formats.ofTotal(Math.min(progress.probesDone(), progress.probesTotal()), progress.probesTotal(), noun);
    }

    /** "Finding hosts · 6 up · about 8 s left". */
    static String progressDetail(ScanProgress progress) {
        StringBuilder out = new StringBuilder(progress.phase().label());
        out.append(" · ").append(Formats.count(progress.hostsUp())).append(" up");
        Duration remaining = progress.remaining();
        if (remaining != null && !remaining.isZero()) {
            out.append(" · ").append(remaining.toSeconds() < 60
                    ? Formats.duration(Duration.ofSeconds(Math.max(1, remaining.toSeconds()))) + " left"
                    : Formats.estimate(remaining) + " left");
        }
        return out.toString();
    }

    /** The word of a finished state: "Done", "Stopped", "Failed". */
    static String outcomeWord(ScanResult result) {
        return switch (result.state()) {
            case COMPLETED -> "Done";
            case CANCELLED -> "Stopped";
            case FAILED -> "Failed";
            case RUNNING -> "Scanning";
        };
    }

    /** "26 of 254 up". */
    static String outcomeCount(ScanResult result) {
        long scanned = Math.max(result.hostsScanned(), result.hosts().size());
        return Formats.count(result.hostsUp()) + " of " + Formats.count(scanned) + " up";
    }

    /** "66 open ports · 10 s · TerraScope 0.1.0". */
    static String outcomeDetail(ScanResult result) {
        String engine = result.engineVersion() == null || result.engineVersion().isBlank() ? "" : " · " + result.engineVersion();
        return Formats.plural(result.openPorts(), "open port", "open ports") + " · "
                + Formats.duration(result.duration()) + engine;
    }

    /** List header: "6 devices", "6 devices, 2 new". */
    static String devicesHeading(int count, int fresh) {
        return Formats.plural(count, "device", "devices") + (fresh > 0 ? ", " + Formats.count(fresh) + " new" : "");
    }

    // Hosts ----------------------------------------------------------------------------------------

    /** Second line of a device row: name, vendor, or what answered. */
    static String secondLine(Host host) {
        List<String> parts = new ArrayList<>();
        if (!host.hostnames().isEmpty()) {
            parts.add(host.hostnames().getFirst());
        }
        if (host.vendor() != null && !host.vendor().isBlank()) {
            parts.add(host.vendor());
        }
        if (parts.isEmpty()) {
            parts.add("No name");
        }
        return String.join(" · ", parts);
    }

    /** "5 open", "no open ports" for hosts whose ports were scanned; empty otherwise. */
    static String openPortsShort(Host host) {
        if (host.probedPortCount() == 0) {
            return "";
        }
        int open = host.openPortCount();
        return open == 0 ? "none open" : Formats.count(open) + " open";
    }

    /** "Up, answered ARP · 2.1 ms". */
    static String statusLine(Host host) {
        StringBuilder out = new StringBuilder(switch (host.status()) {
            case UP -> "Up";
            case DOWN -> "Down";
            case UNKNOWN -> "Unknown";
        });
        String reason = reasonWords(host.statusReason());
        if (!reason.isEmpty()) {
            out.append(", ").append(reason);
        }
        if (host.rttMicros() >= 0) {
            out.append(" · ").append(latency(host.rttMicros()));
        }
        return out.toString();
    }

    static String reasonWords(String reason) {
        if (reason == null || reason.isBlank()) {
            return "";
        }
        if (reason.startsWith("tcp-response:")) {
            return "answered on port " + reason.substring("tcp-response:".length());
        }
        return switch (reason) {
            case "arp-response" -> "answered ARP";
            case "echo-reply" -> "answered ping";
            case "neighbor-table" -> "in this computer's neighbour table";
            case "user-set" -> "treated as up";
            case "localhost-response" -> "this computer";
            default -> reason;
        };
    }

    /** "850 µs", "2.1 ms", "120 ms". */
    static String latency(long micros) {
        if (micros < 1000) {
            return micros + Formats.THIN + "µs";
        }
        double ms = micros / 1000.0;
        return (ms < 10 ? String.format(Locale.ROOT, "%.1f", ms) : Long.toString(Math.round(ms))) + Formats.THIN + "ms";
    }

    /** "Windows 10 or 11 · 72 % confidence · nmap". */
    static String osLine(OsGuess guess) {
        String name = guess.detail() == null || guess.detail().isBlank() ? guess.family() : guess.detail();
        String source = "nmap".equalsIgnoreCase(guess.source()) ? "from nmap" : "a heuristic guess";
        return name + " · " + guess.confidence() + Formats.THIN + "% confidence, " + source;
    }

    /** "995 closed (conn-refused)". */
    static String groupWords(PortGroup group) {
        String words = Formats.count(group.count()) + " " + group.protocol().label() + " " + group.state().label();
        return group.reason() == null || group.reason().isBlank() ? words : words + " (" + group.reason() + ")";
    }

    /** The service column: "ssh", "unknown", or empty for ports that are not open. */
    static String serviceName(ServiceInfo service) {
        return service == null ? "" : service.name();
    }

    /** Product and version without the name: "OpenSSH 9.6p1 (protocol 2.0)". */
    static String productLine(ServiceInfo service) {
        if (service == null || service.product() == null || service.product().isBlank()) {
            return service != null && service.extraInfo() != null ? service.extraInfo() : "";
        }
        String text = service.describe();
        return service.extraInfo() == null || service.extraInfo().isBlank() ? text : text + " (" + service.extraInfo() + ")";
    }

    /** How a service was identified, in words. */
    static String methodWords(ServiceInfo service) {
        String how = switch (service.method() == null ? "none" : service.method()) {
            case "banner" -> "Identified from its banner";
            case "http" -> "Identified from its HTTP answer";
            case "tls" -> "Identified from its TLS handshake";
            case "tls+http" -> "Identified from its TLS handshake and HTTP answer";
            case "table" -> "Guessed from the port number";
            case "nmap-probed" -> "Identified by nmap's probes";
            case "nmap-table" -> "Guessed by nmap from the port number";
            default -> "Not identified";
        };
        return how + " · confidence " + service.confidence() + " of 10";
    }

    static Chip.Variant severityVariant(Severity severity) {
        return switch (severity) {
            case HIGH -> Chip.Variant.DANGER;
            case MEDIUM -> Chip.Variant.WARNING;
            case LOW -> Chip.Variant.NEUTRAL;
            case INFO -> Chip.Variant.INFO;
        };
    }

    /** "closed → open", "open (ssh → OpenSSH 9.7)", "no longer listed". */
    static String changeWords(PortChange change) {
        String before = change.before() == null ? "not listed" : change.before().label();
        String after = change.after() == null ? "not listed" : change.after().label();
        String states = change.before() == change.after() ? after : before + " → " + after;
        boolean serviceChanged = change.serviceBefore() != null && change.serviceAfter() != null
                && !change.serviceBefore().equals(change.serviceAfter());
        if (serviceChanged) {
            return states + " · " + change.serviceBefore() + " → " + change.serviceAfter();
        }
        if (change.serviceAfter() != null && change.after() == PortState.OPEN) {
            return states + " · " + change.serviceAfter();
        }
        if (change.serviceBefore() != null && change.after() != PortState.OPEN) {
            return states + " · was " + change.serviceBefore();
        }
        return states;
    }

    /** {@code +}, {@code -} or {@code ~} as a word for the accessible text. */
    static String changeKind(PortChange change) {
        if (change.opened() || (change.before() == null && change.after() != null)) {
            return "Added";
        }
        if (change.closed() || change.after() == null) {
            return "Removed";
        }
        return "Changed";
    }

    /** A useful first command for a device in the terminal; never submitted. */
    static String terminalCommand(Host host) {
        Integer port = host == null ? null : host.openPorts().stream()
                .filter(p -> p.protocol() == com.terrascope.model.scan.TransportProtocol.TCP)
                .map(p -> p.port()).findFirst().orElse(null);
        String address = host == null ? "" : host.address();
        return port == null ? "Test-NetConnection " + address : "Test-NetConnection " + address + " -Port " + port;
    }

    /** "Up to about 2 min" etc. for snapshot tests and the request summary. */
    static String requestSummary(ScanRequest request) {
        return request.targets() + (request.scanPorts() ? " · " + request.ports() : "") + " · "
                + request.engine().label();
    }
}
