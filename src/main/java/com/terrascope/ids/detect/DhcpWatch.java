package com.terrascope.ids.detect;

import com.terrascope.ids.packet.Packet;
import com.terrascope.model.ids.IdsAlert.Severity;

import java.util.LinkedHashSet;
import java.util.Set;

/**
 * Rogue DHCP servers: a second device handing out addresses can send everyone's traffic and DNS
 * through itself. The first DHCP server seen is taken as the real one.
 */
public final class DhcpWatch implements Watcher {

    public static final long SID_ROGUE = 9_000_010;

    private final Set<String> servers = new LinkedHashSet<>();

    @Override
    public String id() {
        return "rogue-dhcp";
    }

    @Override
    public String name() {
        return "Rogue DHCP server";
    }

    @Override
    public String description() {
        return "Warns when a second device starts handing out network addresses. It could send every device's traffic "
                + "and name lookups through itself.";
    }

    @Override
    public void inspect(Packet p, Context context, Sink sink) {
        if (p.dhcpType != 2 && p.dhcpType != 5) {
            return;
        }
        String server = p.dhcpServerId != null ? p.dhcpServerId : p.source;
        if (server == null || servers.contains(server)) {
            return;
        }
        if (servers.isEmpty()) {
            servers.add(server);
            return;
        }
        String known = servers.iterator().next();
        servers.add(server);
        sink.raise(new Finding(id(), SID_ROGUE, server, "A second DHCP server is handing out addresses",
                "Network attack", Severity.HIGH, "DHCP", server, 67, p.dhcpClientMac == null ? "" : p.dhcpClientMac, 68,
                p.timeNanos,
                server + " offered " + (p.dhcpOffered == null ? "an address" : p.dhcpOffered) + " to "
                        + (p.dhcpClientMac == null ? "a device" : p.dhcpClientMac) + "; the DHCP server so far was " + known + ".",
                "A DHCP " + (p.dhcpType == 2 ? "offer" : "acknowledgement") + " from a server other than the first one seen.",
                "If you did not add one (a Pi-hole, a second router, a mesh system), find the device at " + server
                        + " and switch off its DHCP server."));
    }
}
