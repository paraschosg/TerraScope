package com.terrascope.scan;

import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.scan.builtin.ConnectOutcome;
import com.terrascope.scan.builtin.ScanPace;
import com.terrascope.scan.data.ReferenceData;
import com.terrascope.scan.job.PreparedScan;
import com.terrascope.scan.names.HostNameLookup;
import com.terrascope.scan.nmap.NmapArgPolicy;
import com.terrascope.scan.nmap.NmapCommand;
import com.terrascope.scan.nmap.NmapPace;
import com.terrascope.scan.nmap.NmapSetup;
import com.terrascope.scan.spec.AddressSpace;
import com.terrascope.scan.spec.Addresses;
import com.terrascope.scan.spec.IpRange;
import com.terrascope.scan.spec.Ipv4;
import com.terrascope.scan.spec.PortSpec;
import com.terrascope.scan.spec.ResolvedTargets;
import com.terrascope.scan.spec.SpecException;
import com.terrascope.scan.spec.TargetSpec;
import com.terrascope.service.InvalidSpecException;
import com.terrascope.service.InvalidSpecException.Field;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Supplier;

/**
 * Turns a request into a {@link PreparedScan}: validates targets, ports and nmap options, looks
 * host names up, finds the public targets, estimates the duration and, for the nmap engine,
 * builds the exact command line. Sends nothing to a target. Thread-safe.
 */
final class ScanPlanner {

    /** From this many addresses on, the plan says that the scan is large. */
    static final long MANY_ADDRESSES = 4_096;

    private final Supplier<ReferenceData> referenceData;
    private final HostNameLookup names;
    private final Supplier<NmapSetup> nmap;
    private final Supplier<ScanTiming> defaultTiming;
    private final boolean lateRefusals;

    /**
     * @param nmap          the current nmap setup; only asked for requests to the nmap engine
     * @param defaultTiming the timing of a request that names none
     * @param lateRefusals  true on Windows, where short waits cannot tell refused from silent
     */
    ScanPlanner(Supplier<ReferenceData> referenceData, HostNameLookup names, Supplier<NmapSetup> nmap,
                Supplier<ScanTiming> defaultTiming, boolean lateRefusals) {
        this.referenceData = referenceData;
        this.names = names;
        this.nmap = nmap;
        this.defaultTiming = defaultTiming;
        this.lateRefusals = lateRefusals;
    }

    /** Blocks up to two seconds when a host name has no remembered answer. */
    PreparedScan prepare(ScanRequest typed) throws InvalidSpecException {
        ScanRequest request = withDefaults(typed);
        TargetSpec spec;
        try {
            spec = TargetSpec.parse(request.targets());
        } catch (SpecException e) {
            throw invalid(Field.TARGETS, e);
        }
        List<String> warnings = new ArrayList<>();
        Map<String, String> namedAddresses = new LinkedHashMap<>();
        ResolvedTargets targets = resolve(spec, namedAddresses, warnings);
        PortSpec ports = null;
        if (request.scanPorts()) {
            ReferenceData data = referenceData.get();
            try {
                ports = PortSpec.parse(request.ports(), data.topPorts());
            } catch (SpecException e) {
                throw invalid(Field.PORTS, e);
            }
            if (!data.fromNmap() && request.ports().toLowerCase(Locale.ROOT).contains("top")) {
                warnings.add("The most common ports come from " + data.topPorts().source()
                        + ", because Nmap's measured ranking is not available.");
            }
        }
        int portCount = ports == null ? 0 : ports.size();
        List<String> accepted = List.of();
        List<String> commandLine = List.of();
        Duration estimate;
        if (request.engine() == ScanEngineKind.NMAP) {
            NmapSetup setup = nmap.get();
            accepted = validateOptions(setup.policy(), request.extraNmapArguments());
            if (targets.hasIpv4() && targets.hasIpv6()) {
                throw new InvalidSpecException(Field.TARGETS, "Nmap cannot scan IPv4 and IPv6 addresses in one run.",
                        "Scan the IPv6 addresses in a scan of their own, or use the built-in engine.", -1);
            }
            String executable = setup.installation().map(found -> found.executable().toString())
                    .orElse(NmapCommand.UNRESOLVED_EXECUTABLE);
            commandLine = NmapCommand.build(executable, request, ports, targets, accepted);
            estimate = NmapPace.of(request.timing()).estimate(targets.count(), portCount, request.discoverHosts(),
                    request.detectServices(), request.detectOs());
            addNmapWarnings(setup, request, accepted, warnings);
        } else {
            estimate = ScanPace.of(request.timing()).estimate(targets.count(), portCount, request.discoverHosts(),
                    request.detectServices());
            addBuiltInWarnings(request, warnings);
        }
        if (targets.count() >= MANY_ADDRESSES) {
            warnings.add(String.format(Locale.ROOT, "The targets cover %,d addresses. A scan this large takes a"
                    + " while and is noticed by the devices on the network.", targets.count()));
        }
        ScanPlan plan = new ScanPlan(targets.count(), portCount, publicTargets(spec, targets, namedAddresses),
                estimate, warnings, commandLine);
        return new PreparedScan(request, targets, ports, accepted, plan);
    }

    private ScanRequest withDefaults(ScanRequest request) {
        ScanEngineKind engine = request.engine() == null ? ScanEngineKind.BUILT_IN : request.engine();
        ScanTiming timing = request.timing() == null ? defaultTiming.get() : request.timing();
        String profileId = ScanProfile.builtIn().stream().anyMatch(profile -> profile.id().equals(request.profileId()))
                ? request.profileId() : ScanProfile.CUSTOM;
        return new ScanRequest(request.targets(), request.ports(), profileId, engine, request.discoverHosts(),
                request.scanPorts(), request.detectServices(), request.detectOs(),
                timing == null ? ScanTiming.POLITE : timing, request.extraNmapArguments(),
                request.publicTargetsConfirmed());
    }

    /**
     * Replaces every host name by one of its addresses, IPv4 when it has one, so that the engines
     * receive addresses only and scan exactly what the plan shows.
     *
     * @param namedAddresses receives "name (address)" by canonical address, for the plan
     */
    private ResolvedTargets resolve(TargetSpec spec, Map<String, String> namedAddresses, List<String> warnings)
            throws InvalidSpecException {
        List<IpRange> ranges = new ArrayList<>(spec.ranges());
        List<String> ipv6 = new ArrayList<>(spec.ipv6().stream().map(TargetSpec.Typed::value).toList());
        Map<String, List<String>> typedNames = new LinkedHashMap<>();
        if (!spec.hostNames().isEmpty()) {
            Map<String, HostNameLookup.Answer> answers =
                    names.resolveAll(spec.hostNames().stream().map(TargetSpec.Typed::value).toList());
            for (TargetSpec.Typed name : spec.hostNames()) {
                HostNameLookup.Answer answer = answers.get(name.value());
                InetAddress chosen = chosenAddress(name, answer);
                String address = Addresses.canonical(chosen);
                if (spec.isExcluded(chosen)) {
                    warnings.add(name.token() + " stands for " + address + ", which is excluded, so it is not scanned.");
                    continue;
                }
                typedNames.computeIfAbsent(address, key -> new ArrayList<>()).add(name.value());
                namedAddresses.merge(address, name.value(), (first, next) -> first + ", " + next);
                if (chosen instanceof Inet4Address) {
                    ranges.add(IpRange.single(Ipv4.fromInetAddress(chosen)));
                } else {
                    ipv6.add(address);
                }
                long sameFamily = answer.addresses().stream()
                        .filter(other -> other.getClass() == chosen.getClass()).map(Addresses::canonical)
                        .distinct().count();
                if (sameFamily > 1) {
                    warnings.add(name.token() + " has " + sameFamily + " addresses; " + address + " is scanned.");
                }
            }
        }
        ResolvedTargets targets = new ResolvedTargets(ranges, ipv6, typedNames);
        if (targets.count() == 0) {
            throw new InvalidSpecException(Field.TARGETS, "Every target is excluded, so nothing is left to scan.",
                    "Remove an exclusion or add more targets.", -1);
        }
        return targets;
    }

    private static InetAddress chosenAddress(TargetSpec.Typed name, HostNameLookup.Answer answer)
            throws InvalidSpecException {
        if (answer == null || answer.status() == HostNameLookup.Status.TIMED_OUT) {
            throw new InvalidSpecException(Field.TARGETS,
                    "The name service did not answer for \"" + name.token() + "\" within two seconds.",
                    "Try again in a moment, or type the device's address instead.", name.position(), name.token());
        }
        if (answer.status() == HostNameLookup.Status.UNKNOWN) {
            throw new InvalidSpecException(Field.TARGETS, "No address was found for \"" + name.token() + "\".",
                    "Check the spelling, or type the device's address instead.", name.position(), name.token());
        }
        return answer.addresses().stream().filter(address -> address instanceof Inet4Address).findFirst()
                .orElse(answer.addresses().getFirst());
    }

    private static List<String> validateOptions(NmapArgPolicy policy, List<String> options)
            throws InvalidSpecException {
        try {
            return policy.validate(options);
        } catch (NmapArgPolicy.RejectedException e) {
            throw new InvalidSpecException(Field.NMAP_ARGUMENTS, e.getMessage(),
                    "Remove this option, or choose what it does with the scan settings.", e.index(),
                    e.index() >= 0 ? e.argument() : null);
        }
    }

    /** Typed ranges and addresses in public space, and names that stand for a public address. */
    private static List<String> publicTargets(TargetSpec spec, ResolvedTargets targets,
                                              Map<String, String> namedAddresses) {
        Set<String> found = new LinkedHashSet<>();
        AddressSpace.publicParts(spec.ranges()).forEach(range -> found.add(range.describe()));
        spec.ipv6().stream().map(TargetSpec.Typed::value)
                .filter(address -> AddressSpace.isPublic(InetAddress.ofLiteral(address)))
                .forEach(found::add);
        namedAddresses.forEach((address, typed) -> {
            if (targets.contains(address) && AddressSpace.isPublic(InetAddress.ofLiteral(address))) {
                found.add(typed + " (" + address + ")");
            }
        });
        return List.copyOf(found);
    }

    private static void addNmapWarnings(NmapSetup setup, ScanRequest request, List<String> accepted,
                                        List<String> warnings) {
        if (setup.installation().isEmpty()) {
            warnings.add("Nmap is not installed, so this scan cannot start. " + setup.availability().advice());
        }
        if (NmapCommand.needsRawPackets(request, accepted)) {
            warnings.add("OS detection, SYN and UDP scans and traceroute need raw network access, which Windows may"
                    + " grant only to administrators. If it refuses, the scan stops and says so; the connect scan"
                    + " works without it.");
        }
        if (NmapCommand.userSetsPace(accepted)) {
            warnings.add("Your Nmap options set the pace, so the " + request.timing().label()
                    + " timing no longer describes this scan.");
        }
    }

    private void addBuiltInWarnings(ScanRequest request, List<String> warnings) {
        if (!request.extraNmapArguments().isEmpty()) {
            warnings.add("The built-in engine does not use Nmap options; they are ignored.");
        }
        if (request.scanPorts() && request.detectOs()) {
            warnings.add("The built-in engine guesses the operating system from the ping reply, the open ports and"
                    + " what services say about themselves. Treat the guess as a hint; Nmap's OS detection is more"
                    + " reliable.");
        }
        ScanPace pace = ScanPace.of(request.timing());
        if (request.scanPorts() && lateRefusals
                && pace.connectTimeoutMillis() < ConnectOutcome.REFUSAL_VISIBLE_AFTER_MILLIS) {
            warnings.add("Windows can take longer than the " + pace.connectTimeoutMillis() + " ms this timing waits to"
                    + " report a refused connection, so ports that stay silent are listed as closed|filtered. The"
                    + " Polite timing waits long enough to tell them apart.");
        }
    }

    private static InvalidSpecException invalid(Field field, SpecException e) {
        return new InvalidSpecException(field, e.getMessage(), e.advice(), e.position(), e.token());
    }
}
