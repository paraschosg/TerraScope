package com.terrascope.demo;

import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.ids.Detector;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.ids.IdsAlert.Origin;
import com.terrascope.model.ids.IdsAlert.Severity;
import com.terrascope.model.ids.IdsStats;
import com.terrascope.model.ids.RuleSet;
import com.terrascope.service.IdsException;
import com.terrascope.service.IdsService;

import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Intrusion detection on the sample network: watching produces the alerts a home network like this
 * really shows (old SMBv1 on the NAS, an FTP password in plain text, a console opening ports with
 * UPnP, a smart TV checking in every minute, LLMNR lookups, a Pi-hole answering DHCP), arriving over
 * a few seconds of sample time and counting up while it runs. Thread-safe.
 */
final class SampleIds implements IdsService, AutoCloseable {

    private static final String ME = SampleNetwork.THIS_COMPUTER;
    private static final String ROUTER = SampleNetwork.GATEWAY;
    private static final String NAS = SampleNetwork.NAS;
    private static final String PI = SampleNetwork.PI;

    /** An alert of the script and when it first fires, in seconds after starting. */
    private record Scripted(int at, IdsAlert alert, int perMinute) {
    }

    private final SampleTime time;
    private final Set<Long> muted = ConcurrentHashMap.newKeySet();
    private final Map<String, Boolean> detectorSwitches = new ConcurrentHashMap<>();
    private final Map<String, Boolean> setSwitches = new ConcurrentHashMap<>();
    private volatile Run current;

    SampleIds(SampleTime time) {
        this.time = Objects.requireNonNull(time);
    }

    @Override
    public Availability availability() {
        return Availability.ready("Ready to watch");
    }

    @Override
    public List<CaptureInterface> interfaces() {
        return List.of(
                new CaptureInterface(SampleNetwork.WIFI_ID, SampleNetwork.WIFI_NAME, SampleNetwork.WIFI_DESCRIPTION,
                        List.of(ME), SampleNetwork.THIS_MAC, false, true, true),
                new CaptureInterface(SampleNetwork.ETHERNET_ID, SampleNetwork.ETHERNET_NAME,
                        SampleNetwork.ETHERNET_DESCRIPTION, List.of(), SampleNetwork.ETHERNET_MAC, false, false, false),
                new CaptureInterface(SampleNetwork.LOOPBACK_ID, SampleNetwork.LOOPBACK_NAME,
                        SampleNetwork.LOOPBACK_DESCRIPTION, List.of("127.0.0.1"), null, true, true, false));
    }

    @Override
    public synchronized Session watch(String interfaceId, Listener listener) throws IdsException {
        busy();
        String name = interfaces().stream().filter(i -> i.id().equals(interfaceId)).map(CaptureInterface::name)
                .findFirst().orElse(SampleNetwork.WIFI_NAME);
        current = new Run(name, true, listener);
        current.start();
        return current;
    }

    @Override
    public synchronized Session analyze(Path file, Listener listener) throws IdsException {
        busy();
        current = new Run(Objects.requireNonNull(file.getFileName()).toString(), false, listener);
        current.start();
        return current;
    }

    private void busy() throws IdsException {
        if (current != null && current.running()) {
            throw new IdsException(IdsException.Kind.BUSY, "Intrusion detection is already running.", "Stop it first.");
        }
    }

    @Override
    public Optional<Session> current() {
        return Optional.ofNullable(current);
    }

    @Override
    public List<RuleSet> ruleSets() {
        return List.of(
                new RuleSet("builtin", "TerraScope rules", true, setSwitches.getOrDefault("builtin", true), 25, List.of(), 0),
                new RuleSet("file:emerging-all.rules", "emerging-all.rules", false,
                        setSwitches.getOrDefault("file:emerging-all.rules", true), 38_412, List.of(
                        new RuleSet.Skipped(212, 2_013_028, "uses byte_test, which TerraScope does not support"),
                        new RuleSet.Skipped(1_408, 2_014_384, "needs Suricata's smb parser"),
                        new RuleSet.Skipped(5_120, 2_018_752, "uses ja3.hash, which TerraScope does not support"),
                        new RuleSet.Skipped(9_901, 2_022_658, "uses tls.cert_subject, which TerraScope does not support")),
                        9_113));
    }

    @Override
    public RuleSet importRules(Path file) throws IdsException {
        throw new IdsException(IdsException.Kind.NOT_AVAILABLE, "This is sample data; rules are not imported.",
                "Start TerraScope without sample data to import rules.");
    }

    @Override
    public void setRuleSetEnabled(String id, boolean enabled) {
        setSwitches.put(id, enabled);
    }

    @Override
    public void removeRuleSet(String id) throws IdsException {
        throw new IdsException(IdsException.Kind.NOT_AVAILABLE, "This is sample data; rules are not removed.", "");
    }

    @Override
    public List<Detector> detectors() {
        return List.of(
                detector("arp-spoofing", "ARP spoofing", "Warns when an address on your network suddenly answers from a "
                        + "different device (above all your router), or one device claims many addresses."),
                detector("rogue-dhcp", "Rogue DHCP server", "Warns when a second device starts handing out network addresses."),
                detector("port-scan", "Port scans and sweeps", "Warns when one device tries many ports of another, or the "
                        + "same port on many devices, within a minute."),
                detector("beaconing", "Beaconing", "Notices a device calling the same internet address at a very regular "
                        + "interval, as malware does when it checks in."),
                detector("dns-misuse", "DNS tunnelling and spoofing", "Notices name lookups far longer or more random than "
                        + "people make, and answers to questions nobody asked."));
    }

    private Detector detector(String id, String name, String description) {
        return new Detector(id, name, description, detectorSwitches.getOrDefault(id, true));
    }

    @Override
    public void setDetectorEnabled(String id, boolean enabled) {
        detectorSwitches.put(id, enabled);
    }

    @Override
    public void mute(long sid, boolean mute) {
        if (mute) {
            muted.add(sid);
        } else {
            muted.remove(sid);
        }
    }

    @Override
    public boolean muted(long sid) {
        return muted.contains(sid);
    }

    @Override
    public void close() {
        Run run = current;
        if (run != null) {
            run.stop();
        }
    }

    /** One sample run: replays the script on sample time. */
    private final class Run implements Session {
        private final String source;
        private final boolean live;
        private final Listener listener;
        private final Instant since = time.now();
        private final Map<String, IdsAlert> alerts = new ConcurrentHashMap<>();
        private volatile boolean running = true;
        private volatile long packets;
        private SampleTime.Handle ticker;
        private int second;

        Run(String source, boolean live, Listener listener) {
            this.source = source;
            this.live = live;
            this.listener = Objects.requireNonNull(listener);
        }

        void start() {
            ticker = time.every(Duration.ofSeconds(1), this::tick);
        }

        private synchronized void tick() {
            if (!running) {
                return;
            }
            second++;
            packets += live ? 180 + (second * 37 % 90) : 4_000;
            Instant now = time.now();
            for (Scripted s : script(since)) {
                if (muted.contains(s.alert().sid())) {
                    continue;
                }
                IdsAlert known = alerts.get(s.alert().key());
                if (known == null && second >= s.at()) {
                    IdsAlert fresh = new IdsAlert(s.alert().key(), s.alert().origin(), s.alert().sid(),
                            s.alert().signature(), s.alert().category(), s.alert().severity(), s.alert().protocol(),
                            s.alert().source(), s.alert().sourcePort(), s.alert().destination(),
                            s.alert().destinationPort(), now, now, 1, s.alert().evidence(), s.alert().rule(),
                            s.alert().advice());
                    alerts.put(fresh.key(), fresh);
                    listener.alert(fresh);
                } else if (known != null && s.perMinute() > 0 && second % Math.max(1, 60 / s.perMinute()) == 0) {
                    IdsAlert again = known.again(now, known.evidence());
                    alerts.put(again.key(), again);
                    listener.alert(again);
                }
            }
            listener.stats(stats());
            if (!live && second >= 8) {
                finish();
            }
        }

        private void finish() {
            running = false;
            if (ticker != null) {
                ticker.cancel();
            }
            listener.stats(stats());
            listener.stopped(null);
        }

        @Override
        public IdsStats stats() {
            return new IdsStats(source, live, running, since, packets, packets * 612, alerts.size(), 38_437,
                    running && live ? 180 + (second * 37 % 90) : 0);
        }

        @Override
        public List<IdsAlert> alerts() {
            List<IdsAlert> list = new ArrayList<>(alerts.values());
            list.sort(Comparator.comparing(IdsAlert::lastSeen).reversed());
            return list;
        }

        @Override
        public boolean running() {
            return running;
        }

        @Override
        public synchronized void stop() {
            if (running) {
                finish();
            }
        }
    }

    private static List<Scripted> script(Instant start) {
        Instant t = start;
        return List.of(
                new Scripted(1, rule(8_000_020, "Old SMBv1 file sharing in use", "Potential corporate privacy violation",
                        Severity.MEDIUM, "TCP", ME, 51744, NAS, 445, t,
                        "....SMBr.....S.....................PC NETWORK PROGRAM 1.0..LANMAN1.0..NT LM 0.12",
                        "alert tcp any any -> any 445 (msg:\"Old SMBv1 file sharing in use\"; flow:to_server,established; "
                                + "content:\"|FF|SMB|72|\"; offset:4; depth:5; threshold:type limit, track by_dst, count 1, "
                                + "seconds 3600; classtype:policy-violation; priority:2; sid:8000020; rev:1;)"), 0),
                new Scripted(1, rule(8_000_022, "LLMNR name lookups (can be abused to capture Windows passwords on the "
                                + "network)", "Generic protocol command decode", Severity.LOW, "UDP", "192.168.1.44", 61420,
                        "224.0.0.252", 5355, t, "..........wpad.....",
                        "alert udp $HOME_NET any -> any 5355 (msg:\"LLMNR name lookups (can be abused to capture Windows "
                                + "passwords on the network)\"; threshold:type limit, track by_src, count 1, seconds 86400; "
                                + "classtype:protocol-command-decode; priority:3; sid:8000022; rev:1;)"), 0),
                new Scripted(2, rule(8_000_010, "Password sent in plain text (FTP)", "Potential corporate privacy violation",
                        Severity.MEDIUM, "TCP", ME, 52011, NAS, 21, t, "USER alex\nPASS ••••••",
                        "alert tcp $HOME_NET any -> any 21 (msg:\"Password sent in plain text (FTP)\"; "
                                + "flow:to_server,established; content:\"PASS \"; depth:5; nocase; classtype:policy-violation; "
                                + "priority:2; sid:8000010; rev:1;)"), 2),
                new Scripted(3, rule(8_000_040, "A program asked the router to open a port (UPnP)",
                        "Potential corporate privacy violation", Severity.LOW, "HTTP", "192.168.1.21", 50210, ROUTER, 49000, t,
                        "POST /upnp/control/WANIPConn1 HTTP/1.1\nSOAPACTION: \"urn:schemas-upnp-org:service:"
                                + "WANIPConnection:1#AddPortMapping\"",
                        "alert http $HOME_NET any -> $HOME_NET any (msg:\"A program asked the router to open a port (UPnP)\"; "
                                + "flow:to_server; content:\"AddPortMapping\"; nocase; classtype:policy-violation; priority:3; "
                                + "sid:8000040; rev:1;)"), 1),
                new Scripted(4, detector(9_000_030, "192.168.1.20 calls 52.94.236.248 every 60 seconds",
                        "Possible command and control", Severity.LOW, "TCP", "192.168.1.20", -1, "52.94.236.248", 443, t,
                        "9 connections to 52.94.236.248:443, 60 seconds apart (varying by 2 %).",
                        "8 or more connections to one address and port at a steady interval between 10 seconds and an hour.",
                        "Often an update check or sync. If you do not recognise 52.94.236.248, see which program it is in "
                                + "Processes (Network column) and check its signature."), 1),
                new Scripted(5, detector(9_000_010, "A second DHCP server is handing out addresses", "Network attack",
                        Severity.HIGH, "DHCP", PI, 67, "F2:6D:0B:A8:51:3E", 68, t,
                        PI + " offered 192.168.1.112 to F2:6D:0B:A8:51:3E; the DHCP server so far was " + ROUTER + ".",
                        "A DHCP offer from a server other than the first one seen.",
                        "If you did not add one (a Pi-hole, a second router, a mesh system), find the device at " + PI
                                + " and switch off its DHCP server."), 0),
                new Scripted(6, rule(8_000_043, "Lookup of a dynamic-DNS name (often legitimate, also used by malware)",
                        "Potentially bad traffic", Severity.LOW, "DNS", PI, 53412, ROUTER, 53, t, "home-alex.duckdns.org",
                        "alert dns $HOME_NET any -> any any (msg:\"Lookup of a dynamic-DNS name (often legitimate, also used "
                                + "by malware)\"; dns.query; pcre:\"/\\.(duckdns\\.org|no-ip\\.(biz|info|org)|ddns\\.net)$/\"; "
                                + "threshold:type limit, track by_src, count 1, seconds 3600; classtype:bad-unknown; "
                                + "priority:3; sid:8000043; rev:1;)"), 0),
                new Scripted(7, detector(9_000_021, "This computer swept port 22 across the network", "Network scan",
                        Severity.INFO, "TCP", ME, -1, "", 22, t,
                        ME + " tried TCP port 22 on 31 hosts within a minute.",
                        "One port on 20 or more hosts from one source in 60 seconds.",
                        "This computer is scanning: TerraScope's Scanner or another tool you started. Nothing to do if "
                                + "that was you."), 0));
    }

    private static IdsAlert rule(long sid, String msg, String category, Severity severity, String protocol, String src,
                                 int sport, String dst, int dport, Instant at, String evidence, String text) {
        return new IdsAlert("rule:builtin:" + sid + "|" + src + "|" + dst, Origin.RULE, sid, msg, category, severity,
                protocol, src, sport, dst, dport, at, at, 1, evidence, text, "");
    }

    private static IdsAlert detector(long sid, String signature, String category, Severity severity, String protocol,
                                     String src, int sport, String dst, int dport, Instant at, String evidence, String how,
                                     String advice) {
        return new IdsAlert("detector:" + sid + "|" + src + ">" + dst, Origin.DETECTOR, sid, signature, category, severity,
                protocol, src, sport, dst, dport, at, at, 1, evidence, how, advice);
    }
}
