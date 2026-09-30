package com.terrascope.demo;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.InvalidSpecException.Field;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

/**
 * Validates a scan request and describes what it would do: how many addresses and ports, which
 * targets are public, a rough upper estimate of the time, warnings, and for the nmap engine the
 * exact argument list. Sends nothing. Stateless.
 */
final class ScanPlanner {

    /** A validated request with its parsed parts. {@code ports} is null when the request scans none. */
    record Planned(ScanPlan plan, ScanTargets targets, ScanPorts ports) {
    }

    static final String OS_NEEDS_ADMIN =
            "OS detection with nmap needs administrator rights. Start TerraScope as administrator, or turn OS detection off.";

    private static final Set<String> ALLOWED_FLAGS = Set.of("-sT", "-sS", "-sU", "-sV", "-O", "-Pn", "-n", "-R", "-6",
            "-F", "-r", "--open", "--reason", "-v", "-vv", "-d", "--traceroute", "--osscan-guess", "--version-light",
            "--version-all", "-T0", "-T1", "-T2", "-T3", "-T4", "-T5", "--disable-arp-ping", "-PE", "-PS", "-PA",
            "-PU", "-PR", "--system-dns");
    private static final Set<String> ALLOWED_WITH_VALUE = Set.of("--top-ports", "--max-retries", "--host-timeout",
            "--min-rate", "--max-rate", "--version-intensity", "--max-parallelism", "--min-parallelism",
            "--scan-delay", "--max-scan-delay", "--exclude", "--ttl", "--source-port", "-g");
    private static final Set<String> NEEDS_ADMIN = Set.of("-sS", "-sU", "-O", "--traceroute");
    private static final Pattern REFUSED = Pattern.compile(
            "-o[NXGSA]?|-iL|-iR|--script.*|--datadir|--servicedb|--versiondb|--resume|--stylesheet|--append-output"
                    + "|--excludefile|-sC|-A|--privileged|--unprivileged|--send-eth|--send-ip|-e|-S|-D|--spoof-mac"
                    + "|--data.*|--proxies");

    private ScanPlanner() {
    }

    static Planned plan(ScanRequest request) throws InvalidSpecException {
        ScanTargets targets = ScanTargets.parse(request.targets(), SampleResolver::lookup);
        ScanPorts ports = request.scanPorts() ? ScanPorts.parse(request.ports()) : null;
        boolean nmap = request.engine() == ScanEngineKind.NMAP;
        if (nmap) {
            checkNmapArguments(request.extraNmapArguments());
        }
        long hosts = targets.count();
        int portCount = ports == null ? 0 : ports.count();
        List<String> warnings = new ArrayList<>();
        if (request.detectOs() && nmap) {
            warnings.add(OS_NEEDS_ADMIN);
        } else if (request.detectOs()) {
            warnings.add("The built-in engine guesses the operating system from open ports and banners; treat the "
                    + "guess as a hint.");
        }
        if (nmap && !request.detectOs() && request.extraNmapArguments().stream().anyMatch(NEEDS_ADMIN::contains)) {
            warnings.add("Some of the extra nmap options need administrator rights; nmap will stop without them.");
        }
        if (!nmap && !request.extraNmapArguments().isEmpty()) {
            warnings.add("Extra nmap options are ignored by the built-in engine.");
        }
        if (targets.hasIpv6() && request.discoverHosts()) {
            warnings.add("IPv6 addresses cannot be swept; each one is probed directly.");
        }
        if (request.scanPorts() && portCount > 10_000 && hosts > 16) {
            warnings.add(String.format(Locale.ROOT, "This scan tries %,d ports on each host that is up. It will take "
                    + "a long time and may upset fragile devices.", portCount));
        }
        if (!request.discoverHosts() && hosts > 1) {
            warnings.add("Without host discovery every address is treated as up, so empty addresses slow the scan down.");
        }
        List<String> commandLine = nmap ? commandLine(request, targets, ports) : List.of();
        ScanPlan plan = new ScanPlan(hosts, portCount, targets.publicTargets(), estimate(request, hosts, portCount),
                warnings, commandLine);
        return new Planned(plan, targets, ports);
    }

    /** True when the request asks nmap for something only an administrator may do. */
    static boolean needsAdministrator(ScanRequest request) {
        return request.engine() == ScanEngineKind.NMAP
                && (request.detectOs() || request.extraNmapArguments().stream().anyMatch(NEEDS_ADMIN::contains));
    }

    private static void checkNmapArguments(List<String> arguments) throws InvalidSpecException {
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i).trim();
            if (REFUSED.matcher(argument).matches() || argument.startsWith("--script")) {
                throw new InvalidSpecException(Field.NMAP_ARGUMENTS, "\"" + argument + "\" is not allowed here.",
                        "TerraScope does not pass options that read or write files or run scripts.", i, argument);
            }
            if (ALLOWED_FLAGS.contains(argument) || argument.matches("-T[0-5]")) {
                continue;
            }
            String name = argument.contains("=") ? argument.substring(0, argument.indexOf('=')) : argument;
            if (ALLOWED_WITH_VALUE.contains(name)) {
                if (!argument.contains("=")) {
                    if (i + 1 >= arguments.size()) {
                        throw new InvalidSpecException(Field.NMAP_ARGUMENTS, "\"" + argument + "\" needs a value.",
                                "Put the value in the next field, for example --top-ports 200.", i, argument);
                    }
                    i++;
                }
                continue;
            }
            throw new InvalidSpecException(Field.NMAP_ARGUMENTS, "\"" + argument + "\" is not an option TerraScope passes on.",
                    "Use the switches of the scanner screen, or options like -sV, --top-ports or --reason.", i, argument);
        }
    }

    private static List<String> commandLine(ScanRequest request, ScanTargets targets, ScanPorts ports) {
        List<String> line = new ArrayList<>();
        line.add(SampleNetwork.NMAP_PATH);
        if (!request.scanPorts()) {
            line.add("-sn");
        } else if (!request.extraNmapArguments().contains("-sS") && !request.extraNmapArguments().contains("-sU")) {
            line.add("-sT");
        }
        if (!request.discoverHosts()) {
            line.add("-Pn");
        }
        line.add(switch (request.timing() == null ? ScanTiming.POLITE : request.timing()) {
            case POLITE -> "-T2";
            case NORMAL -> "-T3";
            case FAST -> "-T4";
        });
        if (ports != null) {
            if (ports.topOnly()) {
                line.add("--top-ports");
                line.add(Integer.toString(ports.count()));
            } else {
                line.add("-p");
                line.add(ports.ranges());
            }
        }
        if (request.detectServices() && request.scanPorts()) {
            line.add("-sV");
        }
        if (request.detectOs()) {
            line.add("-O");
        }
        if (targets.hasIpv6()) {
            line.add("-6");
        }
        line.addAll(request.extraNmapArguments());
        line.add("--stats-every");
        line.add("1s");
        line.add("-oX");
        line.add("-");
        line.addAll(targets.tokens());
        return line;
    }

    /** A rough upper estimate: discovery, then probes on the hosts likely to be up. */
    private static Duration estimate(ScanRequest request, long hosts, int ports) {
        ScanTiming timing = request.timing() == null ? ScanTiming.POLITE : request.timing();
        double sweepRate = switch (timing) {
            case POLITE -> 60;
            case NORMAL -> 200;
            case FAST -> 600;
        };
        double probeRate = switch (timing) {
            case POLITE -> 250;
            case NORMAL -> 1_000;
            case FAST -> 4_000;
        };
        long likelyUp = request.discoverHosts() ? Math.min(hosts, hosts / 8 + 8) : hosts;
        double seconds = 2 + (request.discoverHosts() ? hosts / sweepRate : 0);
        if (request.scanPorts()) {
            seconds += likelyUp * (double) ports / probeRate;
            if (request.detectServices()) {
                seconds += likelyUp * 5 * 1.5 / 10;
            }
        }
        if (request.detectOs()) {
            seconds += 8 + likelyUp * 0.5;
        }
        return Duration.ofSeconds(Math.round(seconds));
    }
}
