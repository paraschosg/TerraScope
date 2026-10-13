package com.terrascope.system;

import com.terrascope.model.system.DiskUsage;
import com.terrascope.model.system.SystemField;
import com.terrascope.model.system.SystemGroup;
import com.terrascope.model.system.SystemUnits;

import java.io.File;
import java.io.IOException;
import java.lang.management.ManagementFactory;
import java.lang.management.MemoryUsage;
import java.net.InetAddress;
import java.net.InterfaceAddress;
import java.net.NetworkInterface;
import java.net.SocketException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.List;
import java.util.Locale;
import java.util.Objects;

/**
 * What the Java runtime itself knows about this computer: enough for a useful report when Windows
 * Management Instrumentation does not answer, plus the runtime TerraScope runs on.
 *
 * @param computerName      from {@code COMPUTERNAME}
 * @param userName          the signed-in Windows user
 * @param osName            e.g. "Windows 11"
 * @param osVersion         e.g. "10.0"
 * @param osArch            e.g. "amd64"
 * @param logicalProcessors processors available to Java
 * @param memoryTotalBytes  physical memory
 * @param memoryFreeBytes   free physical memory
 * @param disks             local drives
 * @param adapters          one group per network interface that is up and not loopback
 * @param runtime           the "TerraScope &amp; Java" fields
 */
record JvmFacts(String computerName, String userName, String osName, String osVersion, String osArch,
                int logicalProcessors, long memoryTotalBytes, long memoryFreeBytes, List<DiskUsage> disks,
                List<SystemGroup> adapters, List<SystemField> runtime) {

    static final String TERRASCOPE_VERSION = "0.1.0";

    JvmFacts {
        computerName = Objects.requireNonNullElse(computerName, "");
        userName = Objects.requireNonNullElse(userName, "");
        osName = Objects.requireNonNullElse(osName, "");
        osVersion = Objects.requireNonNullElse(osVersion, "");
        osArch = Objects.requireNonNullElse(osArch, "");
        disks = List.copyOf(disks);
        adapters = List.copyOf(adapters);
        runtime = List.copyOf(runtime);
    }

    /** Reads this JVM and computer. Never throws; what cannot be read is left out. */
    static JvmFacts read(Path dataFolder) {
        var os = (com.sun.management.OperatingSystemMXBean) ManagementFactory.getOperatingSystemMXBean();
        return new JvmFacts(System.getenv().getOrDefault("COMPUTERNAME", ""), System.getProperty("user.name"),
                System.getProperty("os.name"), System.getProperty("os.version"), System.getProperty("os.arch"),
                Runtime.getRuntime().availableProcessors(), os.getTotalMemorySize(), os.getFreeMemorySize(),
                readDisks(), readAdapters(), readRuntime(dataFolder));
    }

    private static List<DiskUsage> readDisks() {
        List<DiskUsage> disks = new ArrayList<>();
        File[] roots = File.listRoots();
        if (roots == null) {
            return disks;
        }
        for (File root : roots) {
            try {
                FileStore store = Files.getFileStore(root.toPath());
                long total = store.getTotalSpace();
                if (total > 0) {
                    String name = root.getPath().replace("\\", "");
                    disks.add(new DiskUsage(name, store.name(), store.type(), total, store.getUsableSpace()));
                }
            } catch (IOException | SecurityException e) {
                // An empty card reader or a disconnected network drive: nothing to show.
            }
        }
        return disks;
    }

    private static List<SystemGroup> readAdapters() {
        List<SystemGroup> groups = new ArrayList<>();
        try {
            for (NetworkInterface nic : NetworkInterface.networkInterfaces().toList()) {
                if (!nic.isUp() || nic.isLoopback()) {
                    continue;
                }
                List<String> v4 = new ArrayList<>();
                List<String> v6 = new ArrayList<>();
                for (InterfaceAddress address : nic.getInterfaceAddresses()) {
                    InetAddress inet = address.getAddress();
                    String text = inet.getHostAddress().replaceAll("%.*$", "") + "/" + address.getNetworkPrefixLength();
                    (inet.getAddress().length == 4 ? v4 : v6).add(text);
                }
                byte[] mac = nic.getHardwareAddress();
                Fields fields = new Fields()
                        .add("Device", nic.getDisplayName())
                        .add("Status", "Connected")
                        .add("MAC address", mac == null || mac.length == 0 ? ""
                                : HexFormat.ofDelimiter(":").withUpperCase().formatHex(mac))
                        .add("IPv4 address", String.join(", ", v4))
                        .add("IPv6 address", String.join(", ", v6))
                        .add("MTU", nic.getMTU() > 0 ? nic.getMTU() + " bytes" : "");
                fields.addTo(groups, nic.getName());
            }
        } catch (SocketException e) {
            // No interface list: the section stays empty.
        }
        return groups;
    }

    private static List<SystemField> readRuntime(Path dataFolder) {
        MemoryUsage heap = ManagementFactory.getMemoryMXBean().getHeapMemoryUsage();
        Duration running = Duration.ofMillis(ManagementFactory.getRuntimeMXBean().getUptime());
        Fields fields = new Fields()
                .add("TerraScope version", TERRASCOPE_VERSION)
                .add("Data folder", dataFolder == null ? "" : dataFolder.toString())
                .add("Java version", System.getProperty("java.version"))
                .add("Java vendor", System.getProperty("java.vendor"))
                .add("Java virtual machine", System.getProperty("java.vm.name"))
                .add("JavaFX version", System.getProperty("javafx.runtime.version", ""))
                .add("Memory TerraScope uses", SystemUnits.bytes(heap.getUsed()) + " of "
                        + SystemUnits.bytes(heap.getMax() > 0 ? heap.getMax() : heap.getCommitted()) + " allowed")
                .add("Running for", SystemUnits.duration(running))
                .add("Process id", Long.toString(ProcessHandle.current().pid()))
                .add("Operating system as Java sees it", String.join(" ", System.getProperty("os.name", ""),
                        System.getProperty("os.version", ""), System.getProperty("os.arch", "")).strip())
                .add("Default locale", Locale.getDefault().toLanguageTag());
        return fields.group("").fields();
    }
}
