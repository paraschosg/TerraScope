package com.terrascope.scan.net;

import com.terrascope.model.net.LocalInterface;
import com.terrascope.model.net.NetworkContext;
import com.terrascope.scan.spec.Ipv4;

import javax.naming.Context;
import javax.naming.NamingException;
import javax.naming.directory.DirContext;
import javax.naming.directory.InitialDirContext;
import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.net.Inet4Address;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.Hashtable;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Reads this computer's network configuration: adapters from {@link NetworkInterface}, the
 * default route from {@code route print -4} and the DNS servers from the JDK's DNS provider.
 * Everything is a passive read of local configuration; nothing is sent to the network. A read
 * takes a few hundred milliseconds.
 */
public final class LocalNetworkReader {

    /** Networks larger than this prefix are narrowed to the /24 around this computer's address. */
    static final int WIDEST_SUGGESTED_PREFIX = 22;

    private static final Logger LOG = System.getLogger(LocalNetworkReader.class.getName());

    private static final List<String> VIRTUAL_ADAPTER_HINTS = List.of("hyper-v", "virtualbox", "vmware", "virtual",
            "wsl", "tap-", "wintun", "wireguard", "tailscale", "zerotier", "vpn", "loopback", "bluetooth", "docker",
            "npcap", "teredo", "isatap");

    /** Five columns: destination, netmask, gateway, interface address, metric. */
    private static final Pattern ROUTE_ROW = Pattern.compile(
            "^\\s*(\\d{1,3}(?:\\.\\d{1,3}){3})\\s+(\\d{1,3}(?:\\.\\d{1,3}){3})\\s+(\\S+)"
                    + "\\s+(\\d{1,3}(?:\\.\\d{1,3}){3})\\s+(\\d+)\\s*$");

    /**
     * One IPv4 address of an adapter, or an adapter without IPv4 address.
     *
     * @param index         the Windows interface index
     * @param ipv4          dotted address, or null
     * @param prefixLength  0..32; -1 without IPv4 address
     * @param likelyVirtual the driver description names a hypervisor, VPN or similar
     */
    public record Adapter(int index, String systemName, String description, String mac, String ipv4,
                          int prefixLength, boolean up, boolean loopback, boolean likelyVirtual) {
    }

    /**
     * A default route.
     *
     * @param adapterAddress IPv4 address of the adapter the route leaves through
     * @param metric         lower wins
     */
    public record DefaultRoute(String gateway, String adapterAddress, int metric) {
    }

    /** What one read found, before it is shaped into a {@link NetworkContext}. */
    public record Snapshot(List<Adapter> adapters, List<DefaultRoute> defaultRoutes, List<String> dnsServers) {

        public Snapshot {
            adapters = List.copyOf(adapters);
            defaultRoutes = List.copyOf(defaultRoutes);
            dnsServers = List.copyOf(dnsServers);
        }

        /** Address of the gateway of the best default route, or null when there is none. */
        public String defaultGateway() {
            return defaultRoutes.isEmpty() ? null : defaultRoutes.getFirst().gateway();
        }

        /** IPv4 addresses of this computer, loopback included. */
        public Set<String> ownAddresses() {
            Set<String> addresses = new LinkedHashSet<>();
            for (Adapter adapter : adapters) {
                if (adapter.ipv4() != null) {
                    addresses.add(adapter.ipv4());
                }
            }
            return addresses;
        }

        /**
         * @param friendlyNames adapter names as Windows shows them ("Wi-Fi"), by interface index;
         *                      adapters missing from the map are named by their system name
         */
        public NetworkContext toContext(Map<Integer, String> friendlyNames) {
            Optional<Adapter> routed = routedAdapter(adapters, defaultRoutes);
            List<LocalInterface> interfaces = new ArrayList<>();
            for (Adapter adapter : adapters) {
                String name = friendlyNames.getOrDefault(adapter.index(), adapter.systemName());
                boolean carriesDefaultRoute = routed.isPresent() && routed.get().index() == adapter.index()
                        && routed.get().ipv4().equals(adapter.ipv4());
                interfaces.add(new LocalInterface(name, adapter.description(), adapter.ipv4(), adapter.prefixLength(),
                        adapter.mac(), adapter.up(), adapter.loopback(), carriesDefaultRoute));
            }
            return new NetworkContext(interfaces, defaultGateway(), dnsServers,
                    suggestTarget(adapters, defaultRoutes).orElse(null));
        }
    }

    private LocalNetworkReader() {
    }

    /** Never throws: a part that cannot be read is empty. */
    public static Snapshot read() {
        return new Snapshot(readAdapters(), readDefaultRoutes(), readDnsServers());
    }

    static List<Adapter> readAdapters() {
        List<Adapter> adapters = new ArrayList<>();
        List<NetworkInterface> interfaces;
        try {
            interfaces = NetworkInterface.networkInterfaces().toList();
        } catch (SocketException e) {
            LOG.log(Level.DEBUG, "Network adapters cannot be listed", e);
            return adapters;
        }
        for (NetworkInterface networkInterface : interfaces) {
            try {
                addAdapter(networkInterface, adapters);
            } catch (SocketException e) {
                LOG.log(Level.DEBUG, "Adapter disappeared while it was read: " + networkInterface.getName(), e);
            }
        }
        adapters.sort(Comparator.comparingInt(Adapter::index));
        return adapters;
    }

    private static void addAdapter(NetworkInterface networkInterface, List<Adapter> adapters) throws SocketException {
        List<InterfaceAddress> addresses = networkInterface.getInterfaceAddresses();
        if (addresses.isEmpty()) {
            return;
        }
        boolean up = networkInterface.isUp();
        boolean loopback = networkInterface.isLoopback();
        byte[] hardware = networkInterface.getHardwareAddress();
        String systemName = networkInterface.getName();
        String description = networkInterface.getDisplayName() == null ? systemName : networkInterface.getDisplayName();
        String mac = hardware == null || hardware.length != 6 ? null : String.format(Locale.ROOT,
                "%02X:%02X:%02X:%02X:%02X:%02X", hardware[0], hardware[1], hardware[2], hardware[3], hardware[4],
                hardware[5]);
        boolean hasIpv4 = false;
        for (InterfaceAddress address : addresses) {
            if (address.getAddress() instanceof Inet4Address) {
                hasIpv4 = true;
                int prefix = address.getNetworkPrefixLength();
                adapters.add(new Adapter(networkInterface.getIndex(), systemName, description, mac,
                        address.getAddress().getHostAddress(), prefix < 0 || prefix > 32 ? 32 : prefix, up, loopback,
                        looksVirtual(description)));
            }
        }
        if (!hasIpv4) {
            adapters.add(new Adapter(networkInterface.getIndex(), systemName, description, mac, null, -1, up,
                    loopback, looksVirtual(description)));
        }
    }

    static boolean looksVirtual(String description) {
        String lower = description.toLowerCase(Locale.ROOT);
        return VIRTUAL_ADAPTER_HINTS.stream().anyMatch(lower::contains);
    }

    private static List<DefaultRoute> readDefaultRoutes() {
        try {
            CommandRunner.Result result = CommandRunner.run(
                    List.of(CommandRunner.system32("route.exe"), "print", "-4"),
                    Duration.ofSeconds(10), StandardCharsets.ISO_8859_1);
            if (result.succeeded()) {
                return parseRoutePrint(result.output());
            }
            LOG.log(Level.DEBUG, "route print ended with exit code {0}", result.exitCode());
        } catch (IOException e) {
            LOG.log(Level.DEBUG, "route print cannot be run", e);
        }
        return List.of();
    }

    /**
     * The default routes in the output of {@code route print -4}, best first. Independent of the
     * display language: only rows of five columns that start with "0.0.0.0 0.0.0.0" and name a
     * gateway address count, so translated headers, "On-link" routes and the four-column list of
     * persistent routes never match.
     */
    public static List<DefaultRoute> parseRoutePrint(String text) {
        List<DefaultRoute> routes = new ArrayList<>();
        for (String line : text.split("\\R")) {
            Matcher row = ROUTE_ROW.matcher(line);
            boolean isDefaultRoute = row.matches() && row.group(1).equals("0.0.0.0") && row.group(2).equals("0.0.0.0");
            if (!isDefaultRoute || !Ipv4.isValid(row.group(3)) || !Ipv4.isValid(row.group(4))) {
                continue;
            }
            int metric;
            try {
                metric = Integer.parseInt(row.group(5));
            } catch (NumberFormatException e) {
                metric = Integer.MAX_VALUE;
            }
            routes.add(new DefaultRoute(row.group(3), row.group(4), metric));
        }
        routes.sort(Comparator.comparingInt(DefaultRoute::metric));
        return routes;
    }

    /**
     * The JDK's DNS provider (module {@code jdk.naming.dns}) discovers the resolver configuration
     * of the platform when it is given the URL "dns:" and publishes it in its environment.
     */
    private static List<String> readDnsServers() {
        Hashtable<String, String> environment = new Hashtable<>();
        environment.put(Context.INITIAL_CONTEXT_FACTORY, "com.sun.jndi.dns.DnsContextFactory");
        environment.put(Context.PROVIDER_URL, "dns:");
        DirContext context = null;
        try {
            context = new InitialDirContext(environment);
            Object urls = context.getEnvironment().get(Context.PROVIDER_URL);
            return urls == null ? List.of() : parseDnsUrls(urls.toString());
        } catch (NamingException | RuntimeException e) {
            LOG.log(Level.DEBUG, "DNS servers cannot be read", e);
            return List.of();
        } finally {
            if (context != null) {
                try {
                    context.close();
                } catch (NamingException e) {
                    LOG.log(Level.DEBUG, "DNS context did not close", e);
                }
            }
        }
    }

    /** "dns://192.168.1.1 dns://[fe80::1]:53/x" becomes 192.168.1.1 and fe80::1. */
    static List<String> parseDnsUrls(String urls) {
        Set<String> servers = new LinkedHashSet<>();
        for (String url : urls.trim().split("\\s+")) {
            String host = url.startsWith("dns://") ? url.substring(6) : url;
            int slash = host.indexOf('/');
            if (slash >= 0) {
                host = host.substring(0, slash);
            }
            if (host.startsWith("[") && host.contains("]")) {
                host = host.substring(1, host.indexOf(']'));
            } else if (host.chars().filter(c -> c == ':').count() == 1) {
                host = host.substring(0, host.indexOf(':'));
            }
            if (!host.isBlank()) {
                servers.add(host);
            }
        }
        return List.copyOf(servers);
    }

    /** The adapter address the best default route leaves through. */
    static Optional<Adapter> routedAdapter(List<Adapter> adapters, List<DefaultRoute> routes) {
        for (DefaultRoute route : routes) {
            for (Adapter adapter : adapters) {
                if (usable(adapter) && route.adapterAddress().equals(adapter.ipv4())) {
                    return Optional.of(adapter);
                }
            }
        }
        return Optional.empty();
    }

    /**
     * The network to offer as scan target, in CIDR form: the one of the default route, else the
     * first private network that is up, physical adapters first. Networks wider than /22 are
     * narrowed to the /24 around this computer. Empty when the address is public or nothing fits:
     * a public network is never suggested.
     */
    static Optional<String> suggestTarget(List<Adapter> adapters, List<DefaultRoute> routes) {
        Optional<Adapter> routed = routedAdapter(adapters, routes);
        if (routed.isPresent()) {
            return localNetworkOf(routed.get());
        }
        Adapter best = null;
        for (Adapter adapter : adapters) {
            if (!usable(adapter) || !Ipv4.isPrivate(Ipv4.parse(adapter.ipv4()))) {
                continue;
            }
            if (best == null || (best.likelyVirtual() && !adapter.likelyVirtual())) {
                best = adapter;
            }
        }
        return best == null ? Optional.empty() : localNetworkOf(best);
    }

    private static boolean usable(Adapter adapter) {
        return adapter.ipv4() != null && adapter.up() && !adapter.loopback();
    }

    private static Optional<String> localNetworkOf(Adapter adapter) {
        long address = Ipv4.parse(adapter.ipv4());
        if (!Ipv4.isPrivate(address) && !Ipv4.isCgnat(address)) {
            return Optional.empty();
        }
        int prefix = adapter.prefixLength() < WIDEST_SUGGESTED_PREFIX ? 24 : adapter.prefixLength();
        return Optional.of(Ipv4.cidrOf(address, prefix));
    }
}
