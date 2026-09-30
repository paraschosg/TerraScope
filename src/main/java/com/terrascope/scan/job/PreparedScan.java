package com.terrascope.scan.job;

import com.terrascope.model.scan.ScanPlan;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.scan.spec.PortSpec;
import com.terrascope.scan.spec.ResolvedTargets;

import java.util.List;

/**
 * A request that passed validation, with everything an engine needs to run it.
 *
 * @param request         the request with its defaults filled in: the timing is never null
 * @param targets         the addresses to scan; host names are already resolved
 * @param ports           the ports per host; null when the request scans no ports
 * @param acceptedOptions the user's nmap options as the allow-list returned them; empty for the
 *                        built-in engine
 * @param plan            what the user was shown
 */
public record PreparedScan(
        ScanRequest request,
        ResolvedTargets targets,
        PortSpec ports,
        List<String> acceptedOptions,
        ScanPlan plan) {

    /**
     * Up to this many targets a scan reads like a list: addresses that did not answer are
     * reported too, so that the user sees what became of each target. Larger scans report the
     * hosts that were found.
     */
    public static final int LISTS_EVERY_TARGET_UP_TO = 16;

    public PreparedScan {
        acceptedOptions = List.copyOf(acceptedOptions);
    }

    /**
     * Whether hosts that did not answer are reported: for short target lists, and whenever the
     * user switched discovery off and so asked for every address to be scanned.
     */
    public boolean reportsSilentHosts() {
        return targets.count() <= LISTS_EVERY_TARGET_UP_TO || !request.discoverHosts();
    }
}
