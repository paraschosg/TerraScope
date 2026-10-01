package com.terrascope.capture.npcap;

import com.sun.jna.NativeLibrary;
import com.sun.jna.platform.win32.Advapi32Util;
import com.sun.jna.platform.win32.WinReg;
import com.terrascope.capture.CaptureDriver;
import com.terrascope.capture.dissect.Address;
import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import org.pcap4j.core.BpfProgram;
import org.pcap4j.core.BpfProgram.BpfCompileMode;
import org.pcap4j.core.NotOpenException;
import org.pcap4j.core.PcapAddress;
import org.pcap4j.core.PcapHandle;
import org.pcap4j.core.PcapHandle.TimestampPrecision;
import org.pcap4j.core.PcapNativeException;
import org.pcap4j.core.PcapNetworkInterface;
import org.pcap4j.core.PcapNetworkInterface.PromiscuousMode;
import org.pcap4j.core.Pcaps;
import org.pcap4j.packet.namednumber.DataLinkType;

import java.io.IOException;
import java.net.DatagramSocket;
import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.charset.Charset;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Comparator;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Npcap through pcap4j. Before the first pcap4j call the Npcap folder is added to JNA's search path
 * for {@code wpcap} and {@code Packet}, so that an installation without WinPcap compatibility mode
 * works too. A missing library surfaces as a {@link LinkageError}, which poisons pcap4j's classes
 * until the JVM restarts; the first outcome of loading is therefore remembered.
 */
public final class NpcapDriver implements CaptureDriver {

    private static final String NPCAP_PARAMETERS = "SYSTEM\\CurrentControlSet\\Services\\npcap\\Parameters";
    private static final String NETWORK_CLASS =
            "SYSTEM\\CurrentControlSet\\Control\\Network\\{4D36E972-E325-11CE-BFC1-08002BE10318}\\";
    private static final Pattern VERSION = Pattern.compile("Npcap version ([0-9.]+)");
    private static final String INSTALL_ADVICE =
            "Install Npcap from npcap.com, then restart TerraScope. Opening capture files works without it.";
    private static final int READ_TIMEOUT_MILLIS = 50;
    private static final int BUFFER_BYTES = 16 << 20;
    private static final int WATCH_SNAP_LENGTH = 64;
    private static final int WATCH_BUFFER_BYTES = 1 << 20;

    private static Availability loaded;

    private static synchronized Availability load() {
        if (loaded != null) {
            return loaded;
        }
        if (System.getProperty("org.slf4j.simpleLogger.log.org.pcap4j") == null) {
            System.setProperty("org.slf4j.simpleLogger.log.org.pcap4j", "error");
        }
        String systemRoot = System.getenv().getOrDefault("SystemRoot", "C:\\Windows");
        try {
            String folder = systemRoot + "\\System32\\Npcap";
            NativeLibrary.addSearchPath("wpcap", folder);
            NativeLibrary.addSearchPath("Packet", folder);
            String version = Pcaps.libVersion();
            Matcher matcher = VERSION.matcher(version);
            loaded = Availability.ready(matcher.find() ? "Npcap " + matcher.group(1) : version);
        } catch (LinkageError | RuntimeException e) {
            loaded = Availability.missing("Npcap is not installed",
                    "Live capture needs the Npcap packet capture driver, and it could not be loaded.",
                    INSTALL_ADVICE);
        }
        return loaded;
    }

    @Override
    public Availability availability() {
        Availability library = load();
        if (!library.available() || !adminOnly()) {
            return library;
        }
        try {
            List<PcapNetworkInterface> devices = Pcaps.findAllDevs();
            if (!devices.isEmpty()) {
                openHandle(devices.getFirst().getName(), 64, false).close();
            }
            return library;
        } catch (PcapNativeException | LinkageError | RuntimeException e) {
            return Availability.missing("Npcap is restricted to administrators",
                    "Npcap was installed with the option that only lets administrators capture.",
                    "Run TerraScope as administrator, or reinstall Npcap without \"Restrict Npcap driver's "
                            + "access to Administrators only\".");
        }
    }

    private static boolean adminOnly() {
        try {
            return Advapi32Util.registryValueExists(WinReg.HKEY_LOCAL_MACHINE, NPCAP_PARAMETERS, "AdminOnly")
                    && Advapi32Util.registryGetIntValue(WinReg.HKEY_LOCAL_MACHINE, NPCAP_PARAMETERS, "AdminOnly") != 0;
        } catch (RuntimeException | LinkageError e) {
            return false;
        }
    }

    private static void requireLoaded() throws CaptureException {
        Availability availability = load();
        if (!availability.available()) {
            throw new CaptureException(Kind.DRIVER_MISSING, availability.title(), availability.advice());
        }
    }

    // Interfaces ---------------------------------------------------------------------------------

    @Override
    public List<CaptureInterface> interfaces() throws CaptureException {
        requireLoaded();
        List<PcapNetworkInterface> devices;
        try {
            devices = Pcaps.findAllDevs();
        } catch (PcapNativeException | RuntimeException | LinkageError e) {
            throw new CaptureException(Kind.FAILED, "The list of adapters could not be read",
                    "Check that the Npcap service is running, then try again.", e);
        }
        InetAddress routeAddress = defaultRouteAddress();
        Map<InetAddress, NetworkInterface> byAddress = new HashMap<>();
        Map<String, NetworkInterface> byDescription = new HashMap<>();
        try {
            for (NetworkInterface system : Collections.list(NetworkInterface.getNetworkInterfaces())) {
                byDescription.putIfAbsent(system.getDisplayName(), system);
                for (InetAddress address : Collections.list(system.getInetAddresses())) {
                    byAddress.put(address, system);
                }
            }
        } catch (SocketException ignored) {
            // Without the system's view the up state and MAC stay unknown.
        }
        List<CaptureInterface> result = new ArrayList<>();
        for (PcapNetworkInterface device : devices) {
            result.add(describe(device, routeAddress, byAddress, byDescription));
        }
        result.sort(Comparator.comparing(CaptureInterface::carriesDefaultRoute).reversed()
                .thenComparing(Comparator.comparing(CaptureInterface::up).reversed())
                .thenComparing(Comparator.comparing((CaptureInterface item) -> item.addresses().isEmpty()))
                .thenComparing(CaptureInterface::loopback)
                .thenComparing(CaptureInterface::name, String.CASE_INSENSITIVE_ORDER));
        return result;
    }

    private static CaptureInterface describe(PcapNetworkInterface device, InetAddress routeAddress,
                                             Map<InetAddress, NetworkInterface> byAddress,
                                             Map<String, NetworkInterface> byDescription) {
        List<String> ipv4 = new ArrayList<>();
        List<String> ipv6 = new ArrayList<>();
        NetworkInterface system = null;
        boolean route = false;
        for (PcapAddress pcapAddress : device.getAddresses()) {
            InetAddress address = pcapAddress.getAddress();
            if (address == null) {
                continue;
            }
            system = system != null ? system : byAddress.get(address);
            route |= address.equals(routeAddress);
            String text = canonical(address);
            (address instanceof Inet4Address ? ipv4 : ipv6).add(text);
        }
        String description = device.getDescription() == null ? "" : device.getDescription();
        if (system == null) {
            system = byDescription.get(description);
        }
        boolean loopback = device.isLoopBack() || device.getName().toLowerCase(Locale.ROOT).contains("npf_loopback");
        List<String> addresses = new ArrayList<>(ipv4);
        addresses.addAll(ipv6);
        return new CaptureInterface(device.getName(), friendlyName(device.getName(), description, loopback),
                description, addresses, mac(system), loopback, loopback || up(system), route);
    }

    private static String canonical(InetAddress address) {
        String text = address.getHostAddress();
        int zone = text.indexOf('%');
        String plain = zone < 0 ? text : text.substring(0, zone);
        return Address.parse(plain).map(Address::text).orElse(plain);
    }

    private static boolean up(NetworkInterface system) {
        try {
            return system != null && system.isUp();
        } catch (SocketException e) {
            return false;
        }
    }

    private static String mac(NetworkInterface system) {
        try {
            byte[] hardware = system == null ? null : system.getHardwareAddress();
            if (hardware == null || hardware.length != 6) {
                return null;
            }
            long value = 0;
            for (byte octet : hardware) {
                value = value << 8 | (octet & 0xff);
            }
            return Address.macText(value);
        } catch (SocketException e) {
            return null;
        }
    }

    /** The name Windows shows, e.g. "Wi-Fi", from the registry; else the description. */
    private static String friendlyName(String deviceName, String description, boolean loopback) {
        if (loopback) {
            return "Loopback";
        }
        int open = deviceName.indexOf('{');
        int close = deviceName.indexOf('}');
        if (open >= 0 && close > open) {
            String guid = deviceName.substring(open, close + 1);
            try {
                String name = Advapi32Util.registryGetStringValue(WinReg.HKEY_LOCAL_MACHINE,
                        NETWORK_CLASS + guid + "\\Connection", "Name");
                if (name != null && !name.isBlank()) {
                    return name;
                }
            } catch (RuntimeException | LinkageError ignored) {
                // No friendly name registered for this adapter.
            }
        }
        return description.isBlank() ? deviceName : description;
    }

    /** The local address of the default route; connecting a UDP socket only looks the route up. */
    private static InetAddress defaultRouteAddress() {
        try (DatagramSocket socket = new DatagramSocket()) {
            socket.connect(new InetSocketAddress(InetAddress.getByAddress(new byte[] {(byte) 192, 0, 2, 1}), 9));
            return socket.getLocalAddress();
        } catch (IOException | RuntimeException e) {
            return null;
        }
    }

    // Filters ------------------------------------------------------------------------------------

    @Override
    public Optional<FilterProblem> checkFilter(String expression) {
        if (expression == null || expression.isBlank()) {
            return Optional.empty();
        }
        if (!load().available()) {
            return Optional.of(new FilterProblem("Capture filters can only be checked when Npcap is installed", -1));
        }
        try {
            BpfProgram program = Pcaps.compileFilter(65_536, DataLinkType.EN10MB, expression, BpfCompileMode.OPTIMIZE,
                    PcapHandle.PCAP_NETMASK_UNKNOWN);
            program.free();
            return Optional.empty();
        } catch (PcapNativeException e) {
            return Optional.of(new FilterProblem(filterMessage(e), -1));
        } catch (RuntimeException | LinkageError e) {
            return Optional.of(new FilterProblem("The capture filter could not be checked: " + e.getMessage(), -1));
        }
    }

    private static String filterMessage(PcapNativeException e) {
        String message = e.getMessage() == null ? "" : e.getMessage().trim();
        if (message.contains("rejects all packets")) {
            return "The capture filter can never match a packet";
        }
        return message.isEmpty() ? "The capture filter is not valid" : "The capture filter is not valid: " + message;
    }

    // Capture ------------------------------------------------------------------------------------

    @Override
    public LiveHandle open(CaptureOptions options) throws CaptureException {
        requireLoaded();
        String id = options.interfaceId();
        boolean known;
        try {
            known = Pcaps.findAllDevs().stream().anyMatch(device -> device.getName().equals(id));
        } catch (PcapNativeException | RuntimeException | LinkageError e) {
            throw new CaptureException(Kind.FAILED, "The list of adapters could not be read",
                    "Check that the Npcap service is running, then try again.", e);
        }
        if (!known) {
            throw new CaptureException(Kind.INTERFACE_NOT_FOUND, "The adapter is not available",
                    "It may have been removed or disabled. Choose another adapter.");
        }
        PcapHandle handle;
        try {
            handle = openHandle(id, options.snapLength(), options.promiscuous());
        } catch (PcapNativeException | RuntimeException | LinkageError e) {
            String message = String.valueOf(e.getMessage()).toLowerCase(Locale.ROOT);
            if (message.contains("denied") || message.contains("permission") || message.contains("access")) {
                throw new CaptureException(Kind.NEEDS_ADMINISTRATOR, "Capturing on this adapter needs administrator "
                        + "rights", "Run TerraScope as administrator, or reinstall Npcap without the "
                        + "administrators-only option.", e);
            }
            throw new CaptureException(Kind.FAILED, "The adapter could not be opened: " + e.getMessage(),
                    "Check that the adapter is enabled, then try again.", e);
        }
        if (!options.captureFilter().isBlank()) {
            try {
                handle.setFilter(options.captureFilter(), BpfCompileMode.OPTIMIZE);
            } catch (PcapNativeException | NotOpenException | RuntimeException e) {
                handle.close();
                String message = e instanceof PcapNativeException nativeProblem
                        ? filterMessage(nativeProblem)
                        : "The capture filter is not valid";
                throw new CaptureException(Kind.INVALID_CAPTURE_FILTER, message,
                        "Correct the capture filter, for example \"tcp port 443\", or leave it empty.", e);
            }
        }
        return new NpcapLiveHandle(handle);
    }

    @Override
    public LiveHandle watch(String interfaceId) throws CaptureException {
        requireLoaded();
        try {
            return new NpcapLiveHandle(new PcapHandle.Builder(interfaceId).snaplen(WATCH_SNAP_LENGTH)
                    .promiscuousMode(PromiscuousMode.NONPROMISCUOUS).timeoutMillis(READ_TIMEOUT_MILLIS)
                    .bufferSize(WATCH_BUFFER_BYTES).build());
        } catch (PcapNativeException | RuntimeException | LinkageError e) {
            throw new CaptureException(Kind.FAILED, "The adapter could not be opened: " + e.getMessage(), "", e);
        }
    }

    /** Opens with nanosecond timestamps, falling back to microseconds where Npcap cannot. */
    static PcapHandle openHandle(String id, int snapLength, boolean promiscuous) throws PcapNativeException {
        PromiscuousMode mode = promiscuous ? PromiscuousMode.PROMISCUOUS : PromiscuousMode.NONPROMISCUOUS;
        try {
            return builder(id, snapLength, mode).timestampPrecision(TimestampPrecision.NANO).build();
        } catch (PcapNativeException nanosecondsRefused) {
            return builder(id, snapLength, mode).build();
        }
    }

    private static PcapHandle.Builder builder(String id, int snapLength, PromiscuousMode mode) {
        return new PcapHandle.Builder(id).snaplen(snapLength).promiscuousMode(mode)
                .timeoutMillis(READ_TIMEOUT_MILLIS).bufferSize(BUFFER_BYTES);
    }

    @Override
    public OfflineHandle openOffline(Path file, Path scratch) throws IOException {
        if (!load().available()) {
            throw new IOException("pcapng files can only be opened when Npcap is installed");
        }
        Path readable = file;
        Path copy = null;
        Charset nativeCharset = Charset.forName(System.getProperty("native.encoding", "UTF-8"));
        if (!nativeCharset.newEncoder().canEncode(file.toAbsolutePath().toString())) {
            copy = Files.createTempFile(scratch, "import-", ".pcapng");
            if (!nativeCharset.newEncoder().canEncode(copy.toAbsolutePath().toString())) {
                Files.deleteIfExists(copy);
                throw new IOException("The file's path has characters Npcap cannot take; move it to a folder with "
                        + "a plain name");
            }
            Files.copy(file, copy, StandardCopyOption.REPLACE_EXISTING);
            readable = copy;
        }
        try {
            PcapHandle handle = Pcaps.openOffline(readable.toAbsolutePath().toString(), TimestampPrecision.NANO);
            return new NpcapOfflineHandle(handle, copy);
        } catch (PcapNativeException | RuntimeException | LinkageError e) {
            if (copy != null) {
                Files.deleteIfExists(copy);
            }
            throw new IOException(e.getMessage() == null ? "The file could not be read" : e.getMessage(), e);
        }
    }
}
