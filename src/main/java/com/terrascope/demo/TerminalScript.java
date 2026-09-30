package com.terrascope.demo;

import com.terrascope.demo.SampleDevice.SamplePort;
import com.terrascope.model.net.Neighbor;
import com.terrascope.model.scan.PortState;

import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * What the sample terminal prints: the PowerShell greeting, a short earlier session, and canned
 * answers about the sample network for a handful of commands. Nothing is run. Immutable.
 */
final class TerminalScript {

    static final String PROMPT = "PS C:\\Users\\alex> ";

    private final List<SampleDevice> devices;
    private final List<Neighbor> neighbors;

    TerminalScript(List<SampleDevice> devices, List<Neighbor> neighbors) {
        this.devices = List.copyOf(devices);
        this.neighbors = List.copyOf(neighbors);
    }

    /** The text shown when the terminal opens, ending with a prompt. */
    String greeting() {
        return "Windows PowerShell\n"
                + "Copyright (C) Microsoft Corporation. All rights reserved.\n\n"
                + "Install the latest PowerShell for new features and improvements! https://aka.ms/PSWindows\n\n"
                + PROMPT + "Get-NetIPAddress -AddressFamily IPv4 -InterfaceAlias Wi-Fi | Select-Object IPAddress, PrefixLength\n\n"
                + "IPAddress    PrefixLength\n"
                + "---------    ------------\n"
                + SampleNetwork.THIS_COMPUTER + "           24\n\n"
                + PROMPT;
    }

    /** True when the command ends the shell. */
    static boolean exits(String commandLine) {
        String command = commandLine.trim().toLowerCase(Locale.ROOT);
        return command.equals("exit") || command.equals("exit 0");
    }

    /** The output of a submitted command line, without the next prompt; may be empty. */
    String answer(String commandLine) {
        String line = commandLine.trim();
        if (line.isEmpty()) {
            return "";
        }
        String[] words = line.split("\\s+");
        String command = words[0].toLowerCase(Locale.ROOT);
        return switch (command) {
            case "ipconfig" -> ipconfig(line.toLowerCase(Locale.ROOT).contains("/all"));
            case "get-netipconfiguration", "gip" -> netIpConfiguration();
            case "test-netconnection", "tnc" -> testConnection(words);
            case "arp" -> arp();
            case "ping" -> words.length < 2 ? "Usage: ping [-n count] target_name\n" : ping(words[words.length - 1]);
            case "cls", "clear", "clear-host" -> "";
            case "hostname" -> SampleNetwork.THIS_HOSTNAME + "\n";
            case "whoami" -> "desk-pc\\alex\n";
            default -> "This is a sample terminal: TerraScope answers ipconfig, Get-NetIPConfiguration,\n"
                    + "Test-NetConnection, arp -a and ping with the sample network. Start TerraScope without\n"
                    + "-Dterrascope.demo=true for a real PowerShell.\n";
        };
    }

    private String ipconfig(boolean all) {
        StringBuilder out = new StringBuilder("\nWindows IP Configuration\n\n");
        if (all) {
            out.append("   Host Name . . . . . . . . . . . . : ").append(SampleNetwork.THIS_HOSTNAME).append('\n')
                    .append("   Primary Dns Suffix  . . . . . . . : \n")
                    .append("   Node Type . . . . . . . . . . . . : Hybrid\n")
                    .append("   IP Routing Enabled. . . . . . . . : No\n\n");
        }
        out.append("Ethernet adapter Ethernet:\n\n")
                .append("   Media State . . . . . . . . . . . : Media disconnected\n")
                .append("   Connection-specific DNS Suffix  . : \n\n")
                .append("Wireless LAN adapter Wi-Fi:\n\n")
                .append("   Connection-specific DNS Suffix  . : ").append(SampleNetwork.DOMAIN).append('\n');
        if (all) {
            out.append("   Description . . . . . . . . . . . : ").append(SampleNetwork.WIFI_DESCRIPTION).append('\n')
                    .append("   Physical Address. . . . . . . . . : ").append(SampleNetwork.THIS_MAC.replace(':', '-'))
                    .append('\n')
                    .append("   DHCP Enabled. . . . . . . . . . . : Yes\n");
        }
        out.append("   IPv6 Address. . . . . . . . . . . : ").append(SampleNetwork.THIS_UNIQUE_LOCAL).append('\n')
                .append("   Link-local IPv6 Address . . . . . : ").append(SampleNetwork.THIS_LINK_LOCAL).append("%14\n")
                .append("   IPv4 Address. . . . . . . . . . . : ").append(SampleNetwork.THIS_COMPUTER).append('\n')
                .append("   Subnet Mask . . . . . . . . . . . : 255.255.255.0\n")
                .append("   Default Gateway . . . . . . . . . : ").append(SampleNetwork.GATEWAY_LINK_LOCAL)
                .append("%14\n")
                .append("                                       ").append(SampleNetwork.GATEWAY).append('\n');
        if (all) {
            out.append("   DNS Servers . . . . . . . . . . . : ").append(SampleNetwork.PI).append('\n')
                    .append("                                       ").append(SampleNetwork.GATEWAY).append('\n');
        }
        out.append("\nEthernet adapter ").append(SampleNetwork.VIRTUAL_NAME).append(":\n\n")
                .append("   Connection-specific DNS Suffix  . : \n")
                .append("   Link-local IPv6 Address . . . . . : fe80::215:5dff:fe3b:7a01%27\n")
                .append("   IPv4 Address. . . . . . . . . . . : ").append(SampleNetwork.VIRTUAL_ADDRESS).append('\n')
                .append("   Subnet Mask . . . . . . . . . . . : 255.255.240.0\n")
                .append("   Default Gateway . . . . . . . . . : \n");
        return out.toString();
    }

    private String netIpConfiguration() {
        return "\n"
                + "InterfaceAlias       : Wi-Fi\n"
                + "InterfaceIndex       : 14\n"
                + "InterfaceDescription : " + SampleNetwork.WIFI_DESCRIPTION + "\n"
                + "NetProfile.Name      : MorganHome\n"
                + "IPv6Address          : " + SampleNetwork.THIS_UNIQUE_LOCAL + "\n"
                + "IPv4Address          : " + SampleNetwork.THIS_COMPUTER + "\n"
                + "IPv6DefaultGateway   : " + SampleNetwork.GATEWAY_LINK_LOCAL + "\n"
                + "IPv4DefaultGateway   : " + SampleNetwork.GATEWAY + "\n"
                + "DNSServer            : " + SampleNetwork.PI + "\n"
                + "                       " + SampleNetwork.GATEWAY + "\n\n"
                + "InterfaceAlias       : " + SampleNetwork.VIRTUAL_NAME + "\n"
                + "InterfaceIndex       : 27\n"
                + "InterfaceDescription : " + SampleNetwork.VIRTUAL_DESCRIPTION + "\n"
                + "IPv4Address          : " + SampleNetwork.VIRTUAL_ADDRESS + "\n"
                + "IPv6DefaultGateway   :\n"
                + "IPv4DefaultGateway   :\n"
                + "DNSServer            : fec0:0:0:ffff::1\n\n";
    }

    private String testConnection(String[] words) {
        String target = "internetbeacon.msedge.net";
        int port = -1;
        for (int i = 1; i < words.length; i++) {
            if (words[i].equalsIgnoreCase("-Port") && i + 1 < words.length) {
                try {
                    port = Integer.parseInt(words[++i]);
                } catch (NumberFormatException notANumber) {
                    return "Test-NetConnection : Cannot process argument transformation on parameter 'Port'.\n";
                }
            } else if (!words[i].startsWith("-")) {
                target = words[i];
            }
        }
        Optional<SampleDevice> device = find(target);
        String address = device.map(SampleDevice::address).orElse(SampleResolver.lookup(target)
                .orElse(target.equals("internetbeacon.msedge.net") ? "13.107.4.52" : null));
        if (address == null) {
            return "WARNING: Name resolution of " + target + " failed\n";
        }
        StringBuilder out = new StringBuilder("\n")
                .append("ComputerName     : ").append(target).append('\n')
                .append("RemoteAddress    : ").append(address).append('\n');
        if (port > 0) {
            int wanted = port;
            boolean open = device.map(found -> openNow(found, wanted)).orElse(wanted == 443 || wanted == 80);
            out.append("RemotePort       : ").append(port).append('\n')
                    .append("InterfaceAlias   : Wi-Fi\n")
                    .append("SourceAddress    : ").append(SampleNetwork.THIS_COMPUTER).append('\n')
                    .append("TcpTestSucceeded : ").append(open ? "True" : "False").append('\n');
            if (!open) {
                out.insert(0, "WARNING: TCP connect to (" + address + " : " + port + ") failed\n");
            }
        } else {
            boolean up = device.map(found -> found.presentAt(0)).orElse(true);
            out.append("InterfaceAlias         : Wi-Fi\n")
                    .append("SourceAddress          : ").append(SampleNetwork.THIS_COMPUTER).append('\n')
                    .append("PingSucceeded          : ").append(up ? "True" : "False").append('\n');
            if (up) {
                out.append("PingReplyDetails (RTT) : ").append(rttMillis(device.orElse(null))).append(" ms\n");
            }
        }
        return out.append('\n').toString();
    }

    private String arp() {
        StringBuilder out = new StringBuilder("\nInterface: ").append(SampleNetwork.THIS_COMPUTER).append(" --- 0xe\n")
                .append("  Internet Address      Physical Address      Type\n");
        for (Neighbor neighbor : neighbors) {
            if (!SampleNetwork.WIFI_NAME.equals(neighbor.interfaceName())) {
                continue;
            }
            String type = neighbor.state().equals("PERMANENT") ? "static" : "dynamic";
            out.append(String.format(Locale.ROOT, "  %-21s %-21s %s%n", neighbor.address(),
                    neighbor.mac().toLowerCase(Locale.ROOT).replace(':', '-'), type));
        }
        return out.toString().replace("\r\n", "\n");
    }

    private String ping(String target) {
        Optional<SampleDevice> device = find(target);
        Optional<String> address = device.map(SampleDevice::address).or(() -> SampleResolver.lookup(target));
        if (address.isEmpty()) {
            return "Ping request could not find host " + target + ". Please check the name and try again.\n";
        }
        String shown = address.get().equals(target) ? target : target + " [" + address.get() + "]";
        StringBuilder out = new StringBuilder("\nPinging ").append(shown).append(" with 32 bytes of data:\n");
        boolean up = device.map(found -> found.presentAt(0)).orElse(true);
        long base = rttMillis(device.orElse(null));
        int received = 0;
        for (int i = 0; i < 4; i++) {
            if (up) {
                long rtt = base + (i * 7 + target.length()) % 5;
                out.append("Reply from ").append(address.get()).append(": bytes=32 time")
                        .append(rtt < 1 ? "<1" : "=" + rtt).append("ms TTL=").append(device.isPresent() ? 64 : 117)
                        .append('\n');
                received++;
            } else {
                out.append("Request timed out.\n");
            }
        }
        out.append("\nPing statistics for ").append(address.get()).append(":\n")
                .append("    Packets: Sent = 4, Received = ").append(received).append(", Lost = ").append(4 - received)
                .append(" (").append((4 - received) * 25).append("% loss),\n");
        return out.toString();
    }

    private Optional<SampleDevice> find(String target) {
        String address = SampleResolver.lookup(target).orElse(target);
        return devices.stream().filter(device -> device.address().equalsIgnoreCase(address)).findFirst();
    }

    private static boolean openNow(SampleDevice device, int port) {
        if (!device.presentAt(0)) {
            return false;
        }
        for (SamplePort candidate : device.ports()) {
            if (candidate.port() == port && candidate.activeAt(0) && candidate.state() == PortState.OPEN) {
                return true;
            }
        }
        return false;
    }

    private static long rttMillis(SampleDevice device) {
        if (device == null) {
            return 14;
        }
        return Math.max(1, device.rttMicros() < 0 ? 38 : Math.round(device.rttMicros() / 1000.0));
    }
}
