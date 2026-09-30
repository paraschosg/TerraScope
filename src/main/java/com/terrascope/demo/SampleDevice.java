package com.terrascope.demo;

import com.terrascope.model.scan.OsGuess;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ServiceInfo;

import java.util.List;

/**
 * One device of the sample network and how it looked over the last weeks. Times are days before
 * the sample world's "now"; a larger number is further in the past. Immutable.
 *
 * @param key            short stable name used by the sample scripts, e.g. "nas"
 * @param address        IPv4 or IPv6 text in canonical form
 * @param mac            upper case, colon separated
 * @param vendor         from the MAC prefix; null for randomised addresses
 * @param hostname       null when the device announces no name
 * @param label          name the sample user gave it, or null
 * @param notes          notes the sample user wrote, or null
 * @param refuses        true = closed ports answer with a reset; false = they stay silent
 * @param silentPorts    of the ports that are not listed, how many stay silent although the
 *                       device refuses the others
 * @param statusReason   how the built-in engine learned that the device is up
 * @param rttMicros      typical round-trip time
 * @param joinedDaysAgo  when the device first appeared on the network
 * @param leftDaysAgo    when it was last there; 0 = it is there now
 * @param away           periods in which it did not answer
 * @param ports          the ports worth listing, with the period in which each looked like this
 * @param osHeuristic    what the built-in engine guesses, best first
 * @param osNmap         what nmap's fingerprinting says, best first; empty = same as heuristic
 */
record SampleDevice(
        String key,
        String address,
        String mac,
        String vendor,
        String hostname,
        String label,
        String notes,
        Role role,
        boolean refuses,
        int silentPorts,
        String statusReason,
        long rttMicros,
        double joinedDaysAgo,
        double leftDaysAgo,
        List<Away> away,
        List<SamplePort> ports,
        List<OsGuess> osHeuristic,
        List<OsGuess> osNmap) {

    enum Role {
        GATEWAY, THIS_COMPUTER, COMPUTER, PHONE, TABLET, PRINTER, STORAGE, TELEVISION, CONSOLE, CAMERA, PLUG,
        SPEAKER, HUB, ACCESS_POINT, APPLIANCE, UNKNOWN
    }

    /** A period without an answer, from the earlier to the later moment. */
    record Away(double fromDaysAgo, double toDaysAgo) {
        boolean covers(double daysAgo) {
            return daysAgo <= fromDaysAgo && daysAgo >= toDaysAgo;
        }
    }

    /**
     * A port of a sample device during a period.
     *
     * @param service       what the built-in engine detects; null for ports that are not open
     * @param nmapService   what nmap detects; null = derived from {@code service}
     * @param sinceDaysAgo  first moment the port looked like this
     * @param untilDaysAgo  last moment; 0 = it still does
     */
    record SamplePort(
            int port,
            PortState state,
            String reason,
            ServiceInfo service,
            ServiceInfo nmapService,
            double sinceDaysAgo,
            double untilDaysAgo) {

        boolean activeAt(double daysAgo) {
            return daysAgo <= sinceDaysAgo && daysAgo >= untilDaysAgo;
        }
    }

    SampleDevice {
        away = List.copyOf(away);
        ports = List.copyOf(ports);
        osHeuristic = List.copyOf(osHeuristic);
        osNmap = List.copyOf(osNmap);
    }

    boolean ipv6() {
        return address.indexOf(':') >= 0;
    }

    boolean gateway() {
        return role == Role.GATEWAY;
    }

    /** Whether the device answered at that moment. */
    boolean presentAt(double daysAgo) {
        if (daysAgo > joinedDaysAgo || daysAgo < leftDaysAgo) {
            return false;
        }
        for (Away period : away) {
            if (period.covers(daysAgo)) {
                return false;
            }
        }
        return true;
    }
}
