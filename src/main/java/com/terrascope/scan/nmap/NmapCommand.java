package com.terrascope.scan.nmap;

import com.terrascope.model.scan.ScanRequest;
import com.terrascope.scan.spec.PortSpec;
import com.terrascope.scan.spec.ResolvedTargets;

import java.util.ArrayList;
import java.util.List;
import java.util.Set;

/**
 * Builds the argument list nmap is started with. Always in this order:
 *
 * <pre>
 *   nmap.exe                                                    absolute path
 *   -oX - --no-stylesheet --stats-every 1s -v --noninteractive  owned by the engine, fixed
 *   -sn | -sT [-Pn] [-sV --version-light] [-O --osscan-limit]   from the request
 *   -T3 --max-rate 150 [--max-retries 2 --max-hostgroup 8 --host-timeout 10m]   from the timing
 *   -p 22,80,443                                                from the validated ports
 *   -6                                                          when the targets are IPv6
 *   ...                                                         user options that passed the allow-list
 *   --                                                          end of options
 *   192.168.1.0/24 ...                                          from the validated targets
 * </pre>
 * No element ever passes through a shell.
 *
 * <p>The request decides what is scanned; user options refine how. Where a user option says the
 * same thing as one of the engine's, the user's is kept and the engine's is left out: a scan
 * type replaces {@code -sT}, a timing template replaces the engine's, and {@code --max-rate},
 * {@code --max-retries}, {@code --max-hostgroup} and {@code --host-timeout} replace their
 * counterparts one by one. Options that would force a harsher pace than the Fast timing never
 * pass the allow-list.
 */
public final class NmapCommand {

    /** What is put in the place of the path while nmap is not installed. */
    public static final String UNRESOLVED_EXECUTABLE = "nmap";

    public static final List<String> ENGINE_OPTIONS =
            List.of("-oX", "-", "--no-stylesheet", "--stats-every", "1s", "-v", "--noninteractive");

    private static final Set<String> SCAN_TYPES = Set.of("-sT", "-sS", "-sU");
    private static final Set<String> VERSION_DEPTHS = Set.of("--version-light", "--version-all", "--version-intensity");
    private static final Set<String> PACE_OPTIONS = Set.of("--max-rate", "--scan-delay", "--max-scan-delay",
            "--max-parallelism", "--max-retries", "--host-timeout", "--max-rtt-timeout", "--initial-rtt-timeout",
            "--min-rtt-timeout");

    private NmapCommand() {
    }

    /**
     * @param executable      absolute path of nmap, or {@link #UNRESOLVED_EXECUTABLE}
     * @param ports           null when the request scans no ports
     * @param acceptedOptions user options as {@link NmapArgPolicy#validate} returned them
     */
    public static List<String> build(String executable, ScanRequest request, PortSpec ports,
                                     ResolvedTargets targets, List<String> acceptedOptions) {
        if (targets.hasIpv4() && targets.hasIpv6()) {
            throw new IllegalArgumentException("nmap cannot scan IPv4 and IPv6 targets in one run");
        }
        NmapPace pace = NmapPace.of(request.timing());
        List<String> command = new ArrayList<>();
        command.add(executable);
        command.addAll(ENGINE_OPTIONS);
        if (!request.scanPorts()) {
            command.add("-sn");
        } else {
            if (acceptedOptions.stream().noneMatch(SCAN_TYPES::contains)) {
                command.add("-sT");
            }
            if (!request.discoverHosts()) {
                addUnlessGiven(command, acceptedOptions, "-Pn");
            }
            if (request.detectServices()) {
                addUnlessGiven(command, acceptedOptions, "-sV");
                if (VERSION_DEPTHS.stream().noneMatch(option -> gives(acceptedOptions, option))) {
                    command.add("--version-light");
                }
            }
            if (request.detectOs()) {
                addUnlessGiven(command, acceptedOptions, "-O");
                addUnlessGiven(command, acceptedOptions, "--osscan-limit");
            }
        }
        if (!givesTemplate(acceptedOptions)) {
            command.add(pace.template());
        }
        addUnlessGiven(command, acceptedOptions, "--max-rate", String.valueOf(pace.maxRate()));
        if (request.scanPorts()) {
            addUnlessGiven(command, acceptedOptions, "--max-retries", String.valueOf(pace.maxRetries()));
            addUnlessGiven(command, acceptedOptions, "--max-hostgroup", String.valueOf(pace.maxHostGroup()));
            addUnlessGiven(command, acceptedOptions, "--host-timeout",
                    pace.hostTimeout(ports.size()).toMinutes() + "m");
            command.add("-p");
            command.add(ports.canonical());
        }
        if (targets.hasIpv6()) {
            command.add("-6");
        }
        command.addAll(acceptedOptions);
        command.add("--");
        command.addAll(targets.toNmapArguments());
        return List.copyOf(command);
    }

    /** True when the user's options set the pace, so that the timing of the request no longer describes the scan. */
    public static boolean userSetsPace(List<String> acceptedOptions) {
        return givesTemplate(acceptedOptions) || PACE_OPTIONS.stream().anyMatch(option -> gives(acceptedOptions, option));
    }

    /** True when the user's options ask for something that sends raw packets. */
    public static boolean needsRawPackets(ScanRequest request, List<String> acceptedOptions) {
        boolean rawScanType = acceptedOptions.contains("-sS") || acceptedOptions.contains("-sU");
        boolean osDetection = request.scanPorts() && (request.detectOs() || acceptedOptions.contains("-O"));
        return rawScanType || osDetection || acceptedOptions.contains("--traceroute");
    }

    private static boolean givesTemplate(List<String> options) {
        return options.stream().anyMatch(option -> option.matches("-T[0-4]"));
    }

    private static boolean gives(List<String> options, String name) {
        return options.stream().anyMatch(option -> option.equals(name) || option.startsWith(name + "="));
    }

    private static void addUnlessGiven(List<String> command, List<String> options, String name, String... value) {
        if (!gives(options, name)) {
            command.add(name);
            command.addAll(List.of(value));
        }
    }
}
