package com.terrascope.scan.net;

import com.google.gson.JsonObject;
import com.google.gson.JsonParseException;
import com.terrascope.model.net.Neighbor;
import com.terrascope.scan.spec.Ipv4;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Passive read of the operating system's IPv4 neighbour (ARP) table. Two sources:
 *
 * <ul>
 *   <li>{@code Get-NetNeighbor} through Windows PowerShell: independent of the display language,
 *       with the real reachability states and adapter names. Costs the 1.3 to 1.7 seconds
 *       PowerShell needs to start.</li>
 *   <li>{@code arp -a}: fast, but its text is translated and arrives in the OEM code page, so
 *       only addresses, MAC addresses and the "--- 0x" of the adapter header are relied on. It
 *       knows DYNAMIC and STATIC, not the reachability state.</li>
 * </ul>
 */
public final class NeighborTable {

    private static final Logger LOG = System.getLogger(NeighborTable.class.getName());

    private static final Pattern ARP_ADAPTER = Pattern.compile(
            "^\\S.*?(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})\\s+-{2,}\\s+0x([0-9A-Fa-f]+)\\s*$");
    private static final Pattern ARP_ENTRY = Pattern.compile(
            "^\\s+(\\d{1,3}\\.\\d{1,3}\\.\\d{1,3}\\.\\d{1,3})\\s+([0-9A-Fa-f]{2}(?:[-:][0-9A-Fa-f]{2}){5})(?:\\s+(\\S+))?\\s*$");

    private static final String NEIGHBOR_SCRIPT =
            "$ErrorActionPreference='Stop';[Console]::OutputEncoding=[Text.Encoding]::UTF8;"
                    + "@(Get-NetNeighbor -AddressFamily IPv4 | Select-Object ifIndex,InterfaceAlias,IPAddress,"
                    + "LinkLayerAddress,@{n='State';e={[int]$_.State}}) | ConvertTo-Json -Compress";

    /** Names of the numeric states of {@code Get-NetNeighbor}, by value. */
    private static final List<String> STATES =
            List.of("UNREACHABLE", "INCOMPLETE", "PROBE", "DELAY", "STALE", "REACHABLE", "PERMANENT");

    private NeighborTable() {
    }

    /** The table as the operating system has it now; empty when it cannot be read. */
    public static List<Neighbor> read() {
        try {
            return readWithPowerShell();
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.DEBUG, "Get-NetNeighbor failed, falling back to arp -a", e);
        }
        try {
            return readWithArp();
        } catch (IOException | RuntimeException e) {
            LOG.log(Level.DEBUG, "arp -a failed", e);
            return List.of();
        }
    }

    static List<Neighbor> readWithPowerShell() throws IOException {
        CommandRunner.Result result = CommandRunner.run(PowerShell.command(NEIGHBOR_SCRIPT),
                Duration.ofSeconds(10), StandardCharsets.UTF_8);
        if (!result.succeeded()) {
            throw new IOException("Get-NetNeighbor ended with exit code " + result.exitCode());
        }
        return parsePowerShellJson(result.output());
    }

    static List<Neighbor> readWithArp() throws IOException {
        CommandRunner.Result result = CommandRunner.run(List.of(CommandRunner.system32("arp.exe"), "-a"),
                Duration.ofSeconds(10), StandardCharsets.ISO_8859_1);
        if (!result.succeeded()) {
            throw new IOException("arp -a ended with exit code " + result.exitCode());
        }
        return parseArp(result.output());
    }

    /** Rows of {@code arp -a}. The adapter is named by its own address, as arp does. */
    public static List<Neighbor> parseArp(String text) {
        List<Neighbor> neighbors = new ArrayList<>();
        String adapterAddress = null;
        for (String line : text.split("\\R")) {
            Matcher adapter = ARP_ADAPTER.matcher(line);
            if (adapter.matches()) {
                adapterAddress = Ipv4.isValid(adapter.group(1)) ? adapter.group(1) : null;
                continue;
            }
            Matcher entry = ARP_ENTRY.matcher(line);
            if (entry.matches() && Ipv4.isValid(entry.group(1))) {
                neighbors.add(new Neighbor(entry.group(1), normaliseMac(entry.group(2)), arpType(entry.group(3)),
                        adapterAddress));
            }
        }
        return neighbors;
    }

    /**
     * The type column is translated and may arrive mangled by the code page, so anything that is
     * not recognisably "dynamic" or "static" becomes UNKNOWN.
     */
    private static String arpType(String word) {
        String lower = word == null ? "" : word.toLowerCase(Locale.ROOT);
        if (lower.startsWith("dyn") || lower.startsWith("din")) {
            return "DYNAMIC";
        }
        if (lower.startsWith("stat") || lower.startsWith("est")) {
            return "STATIC";
        }
        return "UNKNOWN";
    }

    /**
     * Rows of {@code Get-NetNeighbor | ConvertTo-Json}. PowerShell 5.1 prints a bare object for
     * one row and nothing at all for none.
     *
     * @throws JsonParseException when the text is not JSON
     */
    public static List<Neighbor> parsePowerShellJson(String json) {
        List<Neighbor> neighbors = new ArrayList<>();
        for (JsonObject row : PowerShell.rows(json)) {
            String address = PowerShell.text(row, "IPAddress");
            String mac = normaliseMac(PowerShell.text(row, "LinkLayerAddress"));
            if (address != null && mac != null && Ipv4.isValid(address)) {
                int state = PowerShell.number(row, "State", -1);
                neighbors.add(new Neighbor(address, mac,
                        state >= 0 && state < STATES.size() ? STATES.get(state) : "UNKNOWN",
                        PowerShell.text(row, "InterfaceAlias")));
            }
        }
        return neighbors;
    }

    /** Real devices only, one row per address and MAC, keeping the row with the most telling state. */
    public static List<Neighbor> unicastHosts(List<Neighbor> neighbors) {
        Map<String, Neighbor> best = new LinkedHashMap<>();
        for (Neighbor neighbor : neighbors) {
            if (isUnicastHost(neighbor) && !isFailedLookup(neighbor)) {
                best.merge(neighbor.address() + "|" + neighbor.mac(), neighbor,
                        (kept, other) -> rank(other.state()) > rank(kept.state()) ? other : kept);
            }
        }
        return List.copyOf(best.values());
    }

    /**
     * Whether a row is evidence that a device is on the network now. Rows Windows could not
     * resolve prove the opposite, and static rows prove nothing because nobody answered for them.
     */
    public static boolean provesPresence(Neighbor neighbor) {
        return isUnicastHost(neighbor) && !isFailedLookup(neighbor)
                && !"PERMANENT".equals(neighbor.state()) && !"STATIC".equals(neighbor.state());
    }

    /** True for a row that describes one device: a unicast MAC and an address that is no group or loopback address. */
    public static boolean isUnicastHost(Neighbor neighbor) {
        String mac = neighbor.mac();
        if (mac == null || mac.length() != 17 || mac.equals("00:00:00:00:00:00") || !Ipv4.isValid(neighbor.address())) {
            return false;
        }
        boolean groupMac = (Integer.parseInt(mac.substring(0, 2), 16) & 1) == 1;
        long address = Ipv4.parse(neighbor.address());
        return !groupMac && !Ipv4.isMulticastOrBroadcast(address) && !Ipv4.isLoopback(address) && address != 0;
    }

    /** Upper case, colon separated; null when the text does not hold twelve hexadecimal digits. */
    public static String normaliseMac(String text) {
        if (text == null) {
            return null;
        }
        String hex = text.replaceAll("[^0-9A-Fa-f]", "").toUpperCase(Locale.ROOT);
        if (hex.length() != 12) {
            return null;
        }
        StringBuilder mac = new StringBuilder(17);
        for (int i = 0; i < 12; i += 2) {
            if (i > 0) {
                mac.append(':');
            }
            mac.append(hex, i, i + 2);
        }
        return mac.toString();
    }

    private static boolean isFailedLookup(Neighbor neighbor) {
        return "UNREACHABLE".equals(neighbor.state()) || "INCOMPLETE".equals(neighbor.state());
    }

    private static int rank(String state) {
        return switch (state) {
            case "REACHABLE" -> 5;
            case "DELAY", "PROBE" -> 4;
            case "DYNAMIC" -> 3;
            case "STALE" -> 2;
            case "PERMANENT", "STATIC" -> 1;
            default -> 0;
        };
    }
}
