package com.terrascope.ui.scan;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.model.net.UpstreamNetwork;
import com.terrascope.scan.spec.IpRange;
import com.terrascope.scan.spec.Ipv4;
import com.terrascope.scan.spec.TargetSpec;

import java.util.List;
import java.util.Optional;

/**
 * Explains an empty scan of private addresses that are on none of this computer's networks: the
 * probes went to the router, which does not pass them on into a network behind another router
 * (a mesh system in router mode, a second router). Pure function.
 */
final class RemoteNetwork {

    private RemoteNetwork() {
    }

    /**
     * @param targets the scan's target text
     * @param context this computer's adapters; null when not known yet
     * @param upstream networks above this one, which can be reached through the router
     * @return the explanation, or empty when the targets touch a local network, are public, or
     *         cannot be read
     */
    static Optional<String> explain(String targets, NetworkContext context, List<UpstreamNetwork> upstream) {
        if (context == null || targets == null || targets.isBlank()) {
            return Optional.empty();
        }
        List<IpRange> ranges;
        try {
            ranges = TargetSpec.parse(targets).ranges();
        } catch (RuntimeException e) {
            return Optional.empty();
        }
        if (ranges.isEmpty() || !ranges.stream().allMatch(r -> Ipv4.isPrivate(r.start()) && Ipv4.isPrivate(r.end()))) {
            return Optional.empty();
        }
        List<LocalInterface> local = context.interfaces().stream()
                .filter(i -> i.up() && !i.loopback() && i.ipv4() != null && i.prefixLength() > 0
                        && Ipv4.isValid(i.ipv4()) && !Ipv4.isLinkLocal(Ipv4.parse(i.ipv4())))
                .toList();
        if (local.isEmpty()) {
            return Optional.empty();
        }
        for (LocalInterface i : local) {
            long mask = i.prefixLength() >= 32 ? 0xFFFF_FFFFL : (0xFFFF_FFFFL << (32 - i.prefixLength())) & 0xFFFF_FFFFL;
            long start = Ipv4.parse(i.ipv4()) & mask;
            long end = start | (~mask & 0xFFFF_FFFFL);
            for (IpRange r : ranges) {
                if (r.start() <= end && r.end() >= start) {
                    return Optional.empty();
                }
            }
        }
        for (UpstreamNetwork above : upstream) {
            TargetSpec reachable = TargetSpec.parse(above.network());
            if (ranges.stream().anyMatch(r -> reachable.contains(r.start()) || reachable.contains(r.end()))) {
                return Optional.empty();
            }
        }
        LocalInterface main = local.stream().filter(LocalInterface::carriesDefaultRoute).findFirst()
                .orElse(local.getFirst());
        String via = context.defaultGateway() == null ? "the router" : "the router at " + context.defaultGateway();
        return Optional.of(targets.trim() + " is not a network this computer is on (it is " + main.ipv4() + " on "
                + main.name() + "), so the scan went to " + via + ", which does not pass it on. Devices behind "
                + "another router, such as a mesh system in router mode, can only be scanned from that network: "
                + "join its Wi-Fi or plug into it, then scan again.");
    }
}
