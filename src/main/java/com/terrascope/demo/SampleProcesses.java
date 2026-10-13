package com.terrascope.demo;

import com.terrascope.model.Availability;
import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.PerformanceSample;
import com.terrascope.model.process.ProcessDetails;
import com.terrascope.model.process.ProcessFinding;
import com.terrascope.model.process.ProcessFinding.Kind;
import com.terrascope.model.process.ProcessFinding.Level;
import com.terrascope.model.process.ProcessInfo;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.model.process.SignatureCheck;
import com.terrascope.service.ProcessException;
import com.terrascope.service.ProcessService;

import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * The processes of the sample computer DESK-PC: Windows, a browser with many tabs, an editor, a
 * music player, TerraScope itself, a development server listening on port 3000, an updater left
 * running in a temporary folder and an editor extension host whose memory keeps growing. Values
 * wander with sample time. Ending a process removes it until the services are recreated. Thread-safe.
 */
final class SampleProcesses implements ProcessService {

    private static final long MB = 1024L * 1024;
    private static final long GB = 1024 * MB;
    private static final Set<String> CRITICAL = Set.of("system", "registry", "smss.exe", "csrss.exe", "wininit.exe",
            "winlogon.exe", "services.exe", "lsass.exe", "dwm.exe", "memory compression", "fontdrvhost.exe");

    /** A sample process: fixed identity, load as a function of time. */
    private record Spec(long pid, long parentPid, String name, String description, String path, String company,
                        String version, Duration age, double cpuBase, double cpuWave, long memory, long growthPerMinute,
                        long io, int threads, int handles, int session, String user, double gpu) {
    }

    private final SampleTime time;
    private final Instant created;
    private final List<Spec> specs = new ArrayList<>();
    private final Set<Long> ended = ConcurrentHashMap.newKeySet();

    SampleProcesses(SampleTime time) {
        this.time = Objects.requireNonNull(time);
        this.created = time.now();
        build();
    }

    // The sample world ---------------------------------------------------------------------------

    private void build() {
        String system = "NT AUTHORITY\\SYSTEM";
        String service = "NT AUTHORITY\\LOCAL SERVICE";
        String network = "NT AUTHORITY\\NETWORK SERVICE";
        String alex = SampleSystemInfo.COMPUTER_NAME + "\\alex";
        String win = "C:\\Windows\\System32\\";
        Duration boot = Duration.ofDays(2).plusHours(6).plusMinutes(18);
        add(4, 0, "System", "", "", "", "", boot, 0.004, 0.003, 16 * 1024, 0, 40_000, 388, 6_140, 0, system, 0);
        add(116, 4, "Registry", "", "", "", "", boot, 0, 0, 2 * MB, 0, 0, 4, 0, 0, system, 0);
        add(452, 4, "smss.exe", "Windows Session Manager", win + "smss.exe", "Microsoft Corporation", "10.0.26100.1", boot, 0, 0, 1 * MB, 0, 0, 2, 57, 0, system, 0);
        add(628, 612, "csrss.exe", "Client Server Runtime Process", win + "csrss.exe", "Microsoft Corporation", "10.0.26100.1", boot, 0.001, 0, 2 * MB, 0, 0, 14, 724, 0, system, 0);
        add(716, 612, "wininit.exe", "Windows Start-Up Application", win + "wininit.exe", "Microsoft Corporation", "10.0.26100.1", boot, 0, 0, 2 * MB, 0, 0, 1, 171, 0, system, 0);
        add(780, 716, "services.exe", "Services and Controller app", win + "services.exe", "Microsoft Corporation", "10.0.26100.1", boot, 0.002, 0.001, 6 * MB, 0, 0, 9, 841, 0, system, 0);
        add(800, 716, "lsass.exe", "Local Security Authority Process", win + "lsass.exe", "Microsoft Corporation", "10.0.26100.2894", boot, 0.001, 0, 9 * MB, 0, 2_000, 10, 1_633, 0, system, 0);
        add(1004, 700, "winlogon.exe", "Windows Logon Application", win + "winlogon.exe", "Microsoft Corporation", "10.0.26100.1", boot, 0, 0, 3 * MB, 0, 0, 5, 286, 1, system, 0);
        add(1100, 1004, "dwm.exe", "Desktop Window Manager", win + "dwm.exe", "Microsoft Corporation", "10.0.26100.2894", boot, 0.012, 0.01, 92 * MB, 0, 0, 22, 2_310, 1, "Window Manager\\DWM-1", 0.06);
        add(1300, 4, "Memory Compression", "", "", "", "", boot, 0, 0, 412 * MB, 0, 0, 34, 0, 0, system, 0);
        String[] svchost = {"DcomLaunch", "RpcSs", "LSM", "netsvcs", "Dhcp", "EventLog", "Dnscache", "WinHttpAutoProxySvc",
                "AudioSrv", "Schedule", "WpnService", "BITS", "CDPSvc", "WlanSvc", "Themes", "StateRepository", "BFE",
                "mpssvc", "NlaSvc", "DiagTrack", "UsoSvc", "LanmanWorkstation"};
        long pid = 1400;
        for (int i = 0; i < svchost.length; i++, pid += 36) {
            String user = i % 3 == 0 ? system : i % 3 == 1 ? service : network;
            add(pid, 780, "svchost.exe", "Host Process for Windows Services", win + "svchost.exe", "Microsoft Corporation",
                    "10.0.26100.2894", boot, 0.0008 * (i % 4), 0.0006, (3 + (i * 7 % 23)) * MB, 0, i == 11 ? 180_000 : 0,
                    4 + i % 9, 150 + i * 37, 0, user, 0);
        }
        add(2610, 780, "MsMpEng.exe", "Antimalware Service Executable", "C:\\ProgramData\\Microsoft\\Windows Defender\\Platform\\4.18.25080.5-0\\MsMpEng.exe", "Microsoft Corporation", "4.18.25080.5", boot, 0.006, 0.004, 236 * MB, 0, 900_000, 38, 1_204, 0, system, 0);
        add(2950, 780, "spoolsv.exe", "Spooler SubSystem App", win + "spoolsv.exe", "Microsoft Corporation", "10.0.26100.2894", boot, 0, 0, 5 * MB, 0, 0, 9, 488, 0, system, 0);
        Duration session = Duration.ofHours(7).plusMinutes(12);
        add(4120, 4080, "explorer.exe", "Windows Explorer", "C:\\Windows\\explorer.exe", "Microsoft Corporation", "10.0.26100.2894", session, 0.006, 0.006, 142 * MB, 0, 25_000, 128, 4_970, 1, alex, 0.01);
        add(4410, 1004, "sihost.exe", "Shell Infrastructure Host", win + "sihost.exe", "Microsoft Corporation", "10.0.26100.1", session, 0, 0, 14 * MB, 0, 0, 13, 713, 1, alex, 0);
        add(4520, 4120, "SearchHost.exe", "Search", "C:\\Windows\\SystemApps\\MicrosoftWindows.Client.CBS_cw5n1h2txyewy\\SearchHost.exe", "Microsoft Corporation", "2124.33603.40.0", session, 0, 0, 68 * MB, 0, 0, 44, 1_090, 1, alex, 0);
        add(4610, 4120, "SecurityHealthSystray.exe", "Windows Security notification icon", win + "SecurityHealthSystray.exe", "Microsoft Corporation", "10.0.26100.1", session, 0, 0, 2 * MB, 0, 0, 2, 140, 1, alex, 0);
        add(4700, 1400, "RuntimeBroker.exe", "Runtime Broker", win + "RuntimeBroker.exe", "Microsoft Corporation", "10.0.26100.1", session, 0, 0, 9 * MB, 0, 0, 8, 420, 1, alex, 0);
        add(4710, 1400, "RuntimeBroker.exe", "Runtime Broker", win + "RuntimeBroker.exe", "Microsoft Corporation", "10.0.26100.1", session, 0, 0, 6 * MB, 0, 0, 6, 310, 1, alex, 0);
        add(4800, 1400, "ctfmon.exe", "CTF Loader", win + "ctfmon.exe", "Microsoft Corporation", "10.0.26100.1", session, 0.001, 0, 11 * MB, 0, 0, 12, 540, 1, alex, 0);
        add(5020, 4120, "OneDrive.exe", "Microsoft OneDrive", "C:\\Program Files\\Microsoft OneDrive\\OneDrive.exe", "Microsoft Corporation", "25.164.0824.0002", session, 0.002, 0.002, 48 * MB, 0, 60_000, 31, 1_120, 1, alex, 0);
        String chrome = "C:\\Program Files\\Google\\Chrome\\Application\\chrome.exe";
        add(6100, 4120, "chrome.exe", "Google Chrome", chrome, "Google LLC", "129.0.6668.90", Duration.ofHours(6).plusMinutes(40), 0.021, 0.02, 284 * MB, 0, 120_000, 52, 2_210, 1, alex, 0);
        add(6140, 6100, "chrome.exe", "Google Chrome", chrome, "Google LLC", "129.0.6668.90", Duration.ofHours(6).plusMinutes(40), 0.018, 0.015, 312 * MB, 0, 0, 19, 1_034, 1, alex, 0.11);
        for (int i = 0; i < 16; i++) {
            add(6200 + i * 24L, 6100, "chrome.exe", "Google Chrome", chrome, "Google LLC", "129.0.6668.90",
                    Duration.ofHours(6).minusMinutes(i * 19L), 0.0015 * (i % 5), 0.004 * (i % 3), (38 + i * 23 % 210) * MB,
                    0, 0, 14 + i % 6, 280 + i * 11, 1, alex, 0);
        }
        String code = "C:\\Users\\alex\\AppData\\Local\\Programs\\Microsoft VS Code\\Code.exe";
        add(7300, 4120, "Code.exe", "Visual Studio Code", code, "Microsoft Corporation", "1.94.2", Duration.ofHours(4), 0.008, 0.006, 186 * MB, 0, 8_000, 38, 920, 1, alex, 0.02);
        add(7340, 7300, "Code.exe", "Visual Studio Code", code, "Microsoft Corporation", "1.94.2", Duration.ofHours(4), 0.004, 0.003, 94 * MB, 0, 0, 22, 410, 1, alex, 0);
        add(7380, 7300, "Code.exe", "Visual Studio Code", code, "Microsoft Corporation", "1.94.2", Duration.ofHours(4), 0.031, 0.012, 1_310 * MB, 96 * MB, 2_000, 26, 640, 1, alex, 0);
        add(7420, 7300, "node.exe", "Node.js JavaScript Runtime", "C:\\Program Files\\nodejs\\node.exe", "Node.js", "20.17.0", Duration.ofMinutes(48), 0.003, 0.004, 118 * MB, 0, 4_000, 11, 260, 1, alex, 0);
        add(7900, 4120, "Spotify.exe", "Spotify", "C:\\Users\\alex\\AppData\\Roaming\\Spotify\\Spotify.exe", "Spotify Ltd", "1.2.47.364", Duration.ofHours(3).plusMinutes(5), 0.004, 0.003, 212 * MB, 0, 46_000, 41, 870, 1, alex, 0.01);
        add(8210, 4120, "WindowsTerminal.exe", "Windows Terminal", "C:\\Program Files\\WindowsApps\\Microsoft.WindowsTerminal_1.21.2701.0_x64__8wekyb3d8bbwe\\WindowsTerminal.exe", "Microsoft Corporation", "1.21.2701.0", Duration.ofHours(2), 0.001, 0.001, 58 * MB, 0, 0, 17, 610, 1, alex, 0);
        add(8260, 8210, "pwsh.exe", "PowerShell 7", "C:\\Program Files\\PowerShell\\7\\pwsh.exe", "Microsoft Corporation", "7.4.5.500", Duration.ofHours(2), 0, 0, 72 * MB, 0, 0, 21, 540, 1, alex, 0);
        add(8800, 4120, "java.exe", "OpenJDK Platform binary", "C:\\Users\\alex\\.jdks\\temurin-25.0.4\\bin\\java.exe", "Eclipse Adoptium", "25.0.4.0", Duration.ofMinutes(42), 0.019, 0.012, 214 * MB, 0, 12_000, 46, 980, 1, alex, 0.03);
        add(9120, 4120, "updater.exe", "", "C:\\Users\\alex\\AppData\\Local\\Temp\\{2F6C1E0A}\\updater.exe", "", "", Duration.ofMinutes(26), 0.001, 0.001, 9 * MB, 0, 0, 5, 160, 1, alex, 0);
    }

    private void add(long pid, long parent, String name, String description, String path, String company, String version,
                     Duration age, double cpu, double wave, long memory, long growth, long io, int threads, int handles,
                     int session, String user, double gpu) {
        specs.add(new Spec(pid, parent, name, description, path, company, version, age, cpu, wave, memory, growth, io,
                threads, handles, session, user, gpu));
    }

    /** The pid of the sample TerraScope. */
    static final long SELF_PID = 8800;

    // The service --------------------------------------------------------------------------------

    @Override
    public Availability availability() {
        return Availability.ready("Sample processes");
    }

    @Override
    public Monitor monitor(Listener listener) {
        Objects.requireNonNull(listener);
        // The last minute at once, so the charts start full; then one snapshot a second.
        Instant now = time.now();
        for (int ago = 59; ago >= 1; ago--) {
            listener.snapshot(snapshot(now.minusSeconds(ago)));
        }
        SampleTime.Handle handle = time.every(INTERVAL, () -> listener.snapshot(snapshot()));
        return handle::cancel;
    }

    /** What the processes look like now. */
    ProcessSnapshot snapshot() {
        return snapshot(time.now());
    }

    private ProcessSnapshot snapshot(Instant now) {
        double t = now.toEpochMilli() / 1000.0;
        double watched = Math.max(0, Duration.between(created, now).toMillis() / 60_000.0);
        List<ProcessInfo> processes = new ArrayList<>();
        for (Spec s : specs) {
            if (ended.contains(s.pid())) {
                continue;
            }
            double phase = s.pid() * 0.37;
            double cpu = Math.max(0, s.cpuBase() + s.cpuWave() * (wander(t, s.pid()) - 0.8));
            // The extension host has grown for a while already and keeps growing.
            long memory = s.memory() + (long) (s.growthPerMinute() * (3 + watched))
                    + (long) (s.memory() * 0.03 * Math.sin(t / 17 + phase));
            long io = s.io() == 0 ? 0 : (long) (s.io() * (0.6 + 0.4 * Math.sin(t / 2.3 + phase)));
            Instant started = SampleTime.REFERENCE.minus(s.age());
            int[] sockets = socketCounts(s.pid());
            double gpu = s.gpu() == 0 ? 0 : Math.max(0, s.gpu() * (0.7 + 0.3 * Math.sin(t / 1.7 + phase)));
            processes.add(new ProcessInfo(s.pid(), s.parentPid(), s.name(), s.description(), s.path(), started, cpu,
                    Duration.ofSeconds((long) (s.age().toSeconds() * Math.max(s.cpuBase(), 0.0005) * 8)), memory,
                    (long) (memory * 1.6), (long) (memory * 1.25), io * 2 / 3, io / 3, gpu, s.threads(), s.handles(),
                    s.session(), s.user(), sockets[0], sockets[1], s.pid() == SELF_PID));
        }
        processes.sort(Comparator.comparingLong(ProcessInfo::pid));
        double cpuTotal = Math.min(1, processes.stream().mapToDouble(ProcessInfo::cpu).sum() + 0.02);
        List<Double> cores = new ArrayList<>();
        for (int i = 0; i < 8; i++) {
            cores.add(Math.clamp(cpuTotal * (0.6 + 0.8 * ((i * 5 + 3) % 8) / 8.0) + 0.04 * Math.sin(t / 1.9 + i), 0, 1));
        }
        long total = 34_027_000_000L;
        long used = Math.min(total, (long) (12.1 * GB) + processes.stream().mapToLong(ProcessInfo::memoryBytes).sum() / 4);
        PerformanceSample performance = new PerformanceSample(now, cpuTotal, cores, used, total, (long) (5.2 * GB),
                (long) (18.4 * GB), (long) (36.6 * GB),
                (long) (2.4 * MB * wander(t, 11)), (long) (1.1 * MB * wander(t, 23)),
                0.04 + 0.05 * wander(t, 31) / 2,
                (long) (420_000 * wander(t, 41)), (long) (64_000 * wander(t, 53)),
                processes.stream().mapToDouble(p -> Math.max(0, p.gpu())).max().orElse(0),
                processes.size(), processes.stream().mapToInt(ProcessInfo::threads).sum(),
                processes.stream().mapToInt(ProcessInfo::handles).sum(),
                Duration.ofDays(2).plusHours(6).plusMinutes(18).plus(Duration.between(created, now)));
        return new ProcessSnapshot(now, performance, processes, findings(processes, watched));
    }

    /**
     * Believable, not periodic: two slow waves plus a per-second jitter and an occasional burst,
     * about 1 on average, 0..~3. Deterministic in {@code t} and {@code seed}.
     */
    static double wander(double t, long seed) {
        double second = Math.floor(t);
        double jitter = hash(second, seed);
        double burst = hash(Math.floor(t / 7), seed + 7) > 0.85 ? 1.4 * hash(second, seed + 3) : 0;
        return Math.max(0, 0.55 + 0.25 * Math.sin(t / 9.7 + seed) + 0.15 * Math.sin(t / 3.3 + seed * 1.7)
                + 0.45 * jitter + burst);
    }

    private static double hash(double x, long seed) {
        double v = Math.sin(x * 12.9898 + seed * 78.233) * 43758.5453;
        return v - Math.floor(v);
    }

    private List<ProcessFinding> findings(List<ProcessInfo> processes, double watched) {
        List<ProcessFinding> findings = new ArrayList<>();
        Map<Long, ProcessInfo> byPid = new java.util.HashMap<>();
        processes.forEach(p -> byPid.put(p.pid(), p));
        ProcessInfo host = byPid.get(7380L);
        if (host != null) {
            long grown = (long) (96 * MB * (3 + watched));
            findings.add(new ProcessFinding(Kind.MEMORY_GROWTH, Level.WARNING, host.pid(), host.displayName(),
                    host.displayName() + " keeps using more memory: +" + com.terrascope.model.system.SystemUnits.bytes(grown)
                            + " in " + com.terrascope.model.system.SystemUnits.duration(Duration.ofSeconds((long) ((3 + watched) * 60))),
                    "Its private memory rose steadily from 1.28 GB to "
                            + com.terrascope.model.system.SystemUnits.bytes(host.committedBytes()) + ".",
                    "This can be a memory leak. If it keeps growing, save your work and restart Visual Studio Code."));
        }
        ProcessInfo updater = byPid.get(9120L);
        if (updater != null) {
            findings.add(new ProcessFinding(Kind.UNUSUAL_LOCATION, Level.WARNING, updater.pid(), updater.displayName(),
                    updater.displayName() + " runs from a temporary folder", updater.path(),
                    "Installed programs run from Program Files. Installers and updaters may run from here for a moment; "
                            + "anything that stays could be unwanted. Check its signature in the details."));
        }
        ProcessInfo node = byPid.get(7420L);
        if (node != null) {
            findings.add(new ProcessFinding(Kind.LISTENING, Level.INFO, node.pid(), node.displayName(),
                    node.displayName() + " accepts connections from other computers",
                    "Listening on every network on TCP port 3000.",
                    "Fine for a server, a game or a sharing tool you use. If not, close it, or let Windows Firewall block it on public networks."));
        }
        ProcessInfo spotify = byPid.get(7900L);
        if (spotify != null) {
            findings.add(new ProcessFinding(Kind.LISTENING, Level.INFO, spotify.pid(), spotify.displayName(),
                    spotify.displayName() + " accepts connections from other computers",
                    "Listening on every network on TCP port 57621.",
                    "Fine for a server, a game or a sharing tool you use. If not, close it, or let Windows Firewall block it on public networks."));
        }
        return findings;
    }

    private static int[] socketCounts(long pid) {
        return switch ((int) pid) {
            case 6100 -> new int[]{14, 0};
            case 7420 -> new int[]{2, 1};
            case 7900 -> new int[]{6, 2};
            case 5020 -> new int[]{3, 0};
            case 800 -> new int[]{0, 2};
            case 4 -> new int[]{0, 4};
            case 8800 -> new int[]{1, 0};
            default -> new int[]{0, 0};
        };
    }

    @Override
    public ProcessDetails details(long pid, Instant started) throws ProcessException {
        Spec spec = spec(pid);
        return new ProcessDetails(spec.company(), spec.description(), spec.version(), connections(pid));
    }

    private static List<NetConnection> connections(long pid) {
        return switch ((int) pid) {
            case 6100 -> List.of(
                    new NetConnection("TCP", "192.168.1.42", 51022, "142.250.180.4", 443, "Established", pid),
                    new NetConnection("TCP", "192.168.1.42", 51031, "151.101.1.140", 443, "Established", pid),
                    new NetConnection("TCP", "192.168.1.42", 51044, "140.82.121.4", 443, "Established", pid),
                    new NetConnection("TCP", "192.168.1.42", 51060, "104.18.32.7", 443, "Time wait", pid));
            case 7420 -> List.of(
                    new NetConnection("TCP", "0.0.0.0", 3000, "", 0, NetConnection.LISTENING, pid),
                    new NetConnection("TCP", "127.0.0.1", 3000, "127.0.0.1", 51210, "Established", pid),
                    new NetConnection("TCP", "192.168.1.42", 3000, "192.168.1.45", 49822, "Established", pid));
            case 7900 -> List.of(
                    new NetConnection("TCP", "0.0.0.0", 57621, "", 0, NetConnection.LISTENING, pid),
                    new NetConnection("UDP", "0.0.0.0", 57621, "", 0, NetConnection.BOUND, pid),
                    new NetConnection("TCP", "192.168.1.42", 51100, "35.186.224.25", 443, "Established", pid));
            case 8800 -> List.of(new NetConnection("TCP", "192.168.1.42", 51300, "192.168.1.1", 443, "Established", pid));
            default -> List.of();
        };
    }

    @Override
    public SignatureCheck signature(String path) {
        String lower = path.toLowerCase(Locale.ROOT);
        if (lower.contains("\\temp\\")) {
            return new SignatureCheck(SignatureCheck.Status.NOT_SIGNED, "");
        }
        for (Spec s : specs) {
            if (s.path().equalsIgnoreCase(path) && !s.company().isEmpty()) {
                String signer = s.company().equals("Microsoft Corporation")
                        ? (lower.startsWith("c:\\windows\\") ? "Microsoft Windows" : "Microsoft Corporation") : s.company();
                return new SignatureCheck(SignatureCheck.Status.VALID, signer);
            }
        }
        return new SignatureCheck(SignatureCheck.Status.UNKNOWN, "");
    }

    @Override
    public void end(long pid, Instant started) throws ProcessException {
        Spec spec = spec(pid);
        if (pid == SELF_PID) {
            throw new ProcessException(ProcessException.Kind.PROTECTED, "TerraScope will not end itself.",
                    "Close TerraScope from its window instead.");
        }
        if (CRITICAL.contains(spec.name().toLowerCase(Locale.ROOT))) {
            throw new ProcessException(ProcessException.Kind.PROTECTED,
                    spec.name() + " is part of Windows; ending it would crash or sign out Windows.",
                    "Restart the computer if Windows misbehaves.");
        }
        if (spec.session() == 0) {
            throw new ProcessException(ProcessException.Kind.ACCESS_DENIED,
                    "Windows did not let TerraScope end " + spec.name() + ".",
                    "It belongs to Windows or to another user. Start TerraScope as administrator to end it.");
        }
        ended.add(pid);
    }

    @Override
    public void showInExplorer(String path) throws ProcessException {
        throw new ProcessException(ProcessException.Kind.NOT_AVAILABLE, "This is sample data; there is no file to show.",
                "Start TerraScope without sample data to open File Explorer.");
    }

    private Spec spec(long pid) throws ProcessException {
        return specs.stream().filter(s -> s.pid() == pid && !ended.contains(pid)).findFirst()
                .orElseThrow(() -> new ProcessException(ProcessException.Kind.GONE, "That process has already ended.",
                        "The list updates within a second."));
    }
}
