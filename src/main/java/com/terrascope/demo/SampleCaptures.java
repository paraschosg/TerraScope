package com.terrascope.demo;

import com.terrascope.demo.SampleTraffic.Profile;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.capture.ConversationStat;
import com.terrascope.model.capture.Talker;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;

/**
 * Packets and capture summaries of the sample world. Every summary is counted from traffic that
 * {@link SampleTraffic} really generates, through the same statistics a live session keeps, so the
 * protocol mix, talkers and conversations are what the packets say. The work is done once per run
 * of the app, relative to the epoch, and shifted to each world's "now". Thread-safe.
 */
final class SampleCaptures {

    /** Packets in the sample capture file that {@code open} serves. */
    static final int FILE_PACKETS = 5_000;

    private static final long SECOND = 1_000_000_000L;

    /**
     * One capture of the history.
     *
     * @param traffic      which generated capture it shows; the file captures reuse one
     * @param daysAgo      when it started
     * @param fileName     for an opened file: its name, else null
     * @param savedFile    where the user saved it, or null
     */
    private record Script(Traffic traffic, double daysAgo, String sourceName, String fileName, String savedFile,
                          long dropped, CaptureStopReason reason) {
    }

    /** A generated stretch of traffic, counted without keeping the packets. */
    private record Traffic(Profile profile, long seed, Duration length, String filter, long maxPackets) {
    }

    private static final Traffic MORNING = new Traffic(Profile.EVERYDAY, 101, Duration.ofSeconds(240), "", Long.MAX_VALUE);
    private static final Traffic SECURE_WEB = new Traffic(Profile.BROWSING, 102, Duration.ofSeconds(150),
            "tcp port 443", Long.MAX_VALUE);
    private static final Traffic ROUTER_DEBUG = new Traffic(Profile.EVERYDAY, 103, Duration.ofSeconds(60), "",
            Long.MAX_VALUE);
    private static final Traffic BACKUP = new Traffic(Profile.BACKUP, 104, Duration.ofSeconds(240), "", Long.MAX_VALUE);
    private static final Traffic VIDEO = new Traffic(Profile.STREAMING, 105, Duration.ofSeconds(600), "", 20_000);
    private static final Traffic WSL = new Traffic(Profile.VIRTUAL, 106, Duration.ofSeconds(90), "", Long.MAX_VALUE);
    private static final Traffic NIGHT = new Traffic(Profile.QUIET, 107, Duration.ofSeconds(720), "", Long.MAX_VALUE);
    private static final Traffic RECENT = new Traffic(Profile.EVERYDAY, 108, Duration.ofSeconds(95), "", Long.MAX_VALUE);

    private static final String SAVED_BACKUP = "C:\\Users\\alex\\Documents\\Captures\\nas-backup-slow.pcap";

    private static final List<Script> SCRIPTS = List.of(
            new Script(MORNING, 27.9, SampleNetwork.WIFI_NAME, null, null, 0, CaptureStopReason.STOPPED_BY_USER),
            new Script(SECURE_WEB, 23.1, SampleNetwork.WIFI_NAME, null, null, 0, CaptureStopReason.STOPPED_BY_USER),
            new Script(ROUTER_DEBUG, 19.6, null, "router-debug-2026-09-08.pcap", null, 0, CaptureStopReason.END_OF_FILE),
            new Script(BACKUP, 15.2, SampleNetwork.WIFI_NAME, null, SAVED_BACKUP, 214, CaptureStopReason.STOPPED_BY_USER),
            new Script(VIDEO, 12.3, SampleNetwork.WIFI_NAME, null, null, 0, CaptureStopReason.LIMIT_REACHED),
            new Script(WSL, 8.7, SampleNetwork.VIRTUAL_NAME, null, null, 0, CaptureStopReason.STOPPED_BY_USER),
            new Script(NIGHT, 5.4, SampleNetwork.WIFI_NAME, null, null, 0, CaptureStopReason.STOPPED_BY_USER),
            new Script(BACKUP, 2.2, null, "nas-backup-slow.pcap", null, 0, CaptureStopReason.END_OF_FILE),
            new Script(RECENT, 0.15, SampleNetwork.WIFI_NAME, null, null, 0, CaptureStopReason.STOPPED_BY_USER));

    /** Summaries at epoch time, in the order of {@link #SCRIPTS}; computed on first use. */
    private static volatile List<CaptureSummary> atEpoch;
    private static volatile List<PcapFiles.Packet> fileAtEpoch;

    private SampleCaptures() {
    }

    /** The capture history, oldest first, relative to {@code now}. */
    static List<CaptureSummary> history(Instant now) {
        List<CaptureSummary> base = summariesAtEpoch();
        List<CaptureSummary> shifted = new ArrayList<>(base.size());
        for (int i = 0; i < SCRIPTS.size(); i++) {
            Script script = SCRIPTS.get(i);
            CaptureSummary summary = base.get(i);
            Instant startedAt = SampleScans.at(now, script.daysAgo());
            long shift;
            if (script.fileName() == null) {
                shift = nanos(startedAt) - nanos(summary.startedAt());
            } else {
                Instant recorded = startedAt.minus(Duration.ofDays(2)).minus(Duration.ofMinutes(47));
                shift = nanos(recorded) - (summary.firstPacketAt() == null ? 0 : nanos(summary.firstPacketAt()));
            }
            shifted.add(shift(summary, script, startedAt, shift));
        }
        return shifted;
    }

    /**
     * The packets of the sample capture file, recorded {@code firstPacketNanos} onwards. The byte
     * arrays are shared: callers must not change them.
     */
    static List<PcapFiles.Packet> samplePackets(long firstPacketNanos) {
        List<PcapFiles.Packet> base = fileAtEpoch;
        if (base == null) {
            synchronized (SampleCaptures.class) {
                if (fileAtEpoch == null) {
                    SampleTraffic traffic = new SampleTraffic(20_260_929, 0, Profile.EVERYDAY);
                    List<PcapFiles.Packet> packets = new ArrayList<>(FILE_PACKETS);
                    for (int i = 0; i < FILE_PACKETS; i++) {
                        SampleTraffic.Frame frame = traffic.next();
                        packets.add(new PcapFiles.Packet(frame.timestampNanos(), frame.bytes(), frame.bytes().length));
                    }
                    fileAtEpoch = List.copyOf(packets);
                }
                base = fileAtEpoch;
            }
        }
        long shift = firstPacketNanos - base.getFirst().timestampNanos();
        List<PcapFiles.Packet> shifted = new ArrayList<>(base.size());
        for (PcapFiles.Packet packet : base) {
            shifted.add(new PcapFiles.Packet(packet.timestampNanos() + shift, packet.bytes(), packet.originalLength()));
        }
        return shifted;
    }

    private static List<CaptureSummary> summariesAtEpoch() {
        List<CaptureSummary> base = atEpoch;
        if (base != null) {
            return base;
        }
        synchronized (SampleCaptures.class) {
            if (atEpoch == null) {
                List<Traffic> distinct = SCRIPTS.stream().map(Script::traffic).distinct().toList();
                List<TrafficStatistics> counted = distinct.parallelStream().map(SampleCaptures::count).toList();
                List<CaptureSummary> summaries = new ArrayList<>();
                for (int i = 0; i < SCRIPTS.size(); i++) {
                    Script script = SCRIPTS.get(i);
                    TrafficStatistics statistics = counted.get(distinct.indexOf(script.traffic()));
                    Instant startedAt = Instant.EPOCH;
                    Instant stoppedAt = script.fileName() != null
                            ? startedAt.plusMillis(300 + statistics.packets() / 40)
                            : statistics.packets() >= script.traffic().maxPackets() && statistics.lastNanos() > 0
                                    ? TrafficStatistics.instant(statistics.lastNanos()).plusMillis(40)
                                    : startedAt.plus(script.traffic().length()).plusMillis(180);
                    String sessionId = UUID.nameUUIDFromBytes(("terrascope-sample-capture-" + (i + 1))
                            .getBytes(StandardCharsets.UTF_8)).toString();
                    boolean live = script.fileName() == null;
                    summaries.add(statistics.toSummary(sessionId, live ? script.sourceName() : script.fileName(), live,
                            live ? script.traffic().filter() : "", startedAt, stoppedAt, script.dropped(),
                            script.savedFile(), script.reason()));
                }
                atEpoch = List.copyOf(summaries);
            }
            return atEpoch;
        }
    }

    private static TrafficStatistics count(Traffic script) {
        CaptureFilter filter;
        try {
            filter = CaptureFilter.parse(script.filter());
        } catch (CaptureFilter.FilterException e) {
            throw new IllegalStateException("Sample capture filter does not parse: " + script.filter(), e);
        }
        SampleTraffic traffic = new SampleTraffic(script.seed(), 0, script.profile());
        StreamTracker tracker = new StreamTracker();
        TrafficStatistics statistics = new TrafficStatistics();
        long end = script.length().toNanos();
        while (statistics.packets() < script.maxPackets()) {
            SampleTraffic.Frame frame = traffic.next();
            if (frame.timestampNanos() > end) {
                break;
            }
            Dissection d = PacketDissector.dissect(frame.bytes(), frame.bytes().length, null, false);
            if (!filter.matches(d)) {
                continue;
            }
            StreamTracker.Assignment assignment = tracker.track(d);
            statistics.add(frame.timestampNanos(), frame.bytes().length, d.kind, d.source(), d.destination(),
                    tracker.stream(assignment.streamId()), assignment.fromA());
        }
        return statistics;
    }

    private static CaptureSummary shift(CaptureSummary summary, Script script, Instant startedAt, long shift) {
        boolean file = script.fileName() != null;
        Instant stoppedAt = startedAt.plus(Duration.between(summary.startedAt(), summary.stoppedAt()));
        List<ConversationStat> conversations = summary.topConversations().stream()
                .map(stat -> new ConversationStat(stat.addressA(), stat.portA(), stat.addressB(), stat.portB(),
                        stat.protocol(), stat.packetsAToB(), stat.packetsBToA(), stat.bytesAToB(), stat.bytesBToA(),
                        stat.firstSeenNanos() + shift, stat.lastSeenNanos() + shift))
                .toList();
        List<Talker> talkers = summary.topTalkers();
        return new CaptureSummary(summary.sessionId(), summary.sourceName(), summary.live(), summary.captureFilter(),
                startedAt, stoppedAt,
                summary.firstPacketAt() == null ? null : summary.firstPacketAt().plusNanos(shift),
                summary.lastPacketAt() == null ? null : summary.lastPacketAt().plusNanos(shift),
                summary.packets(), summary.bytes(), summary.dropped(), summary.packetsByProtocol(),
                summary.bytesByProtocol(), talkers, conversations, file ? null : summary.savedFile(),
                summary.stopReason());
    }

    private static long nanos(Instant instant) {
        return instant.getEpochSecond() * SECOND + instant.getNano();
    }
}
