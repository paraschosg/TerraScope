package com.terrascope.demo;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Subscription;
import com.terrascope.model.Availability;
import com.terrascope.model.account.Session;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.InterfaceActivity;
import com.terrascope.service.AccountService;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureException.Kind;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.Optional;
import java.util.SplittableRandom;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.atomic.AtomicLong;
import java.util.function.Consumer;

/**
 * Captures on the sample network. The Wi-Fi adapter carries a lively mix of everyday traffic
 * (about 150 packets per second, in bursts), the virtual adapter a few announcements, Ethernet is
 * unplugged and stays silent. {@link #open} reads a real classic pcap file when given one and
 * otherwise serves the sample capture of {@value SampleCaptures#FILE_PACKETS} packets, so any path
 * works in demo mode. Thread-safe; running captures stop when the user signs out.
 */
final class SampleCaptureService implements CaptureService, AutoCloseable {

    private static final Logger LOG = System.getLogger(SampleCaptureService.class.getName());

    private final EventBus events;
    private final AccountService accounts;
    private final SampleTime time;
    private final List<SampleCaptureSession> sessions = new CopyOnWriteArrayList<>();
    private final AtomicLong seeds = new AtomicLong(1);
    private final Subscription signOuts;

    SampleCaptureService(EventBus events, AccountService accounts, SampleTime time) {
        this.events = events;
        this.accounts = accounts;
        this.time = time;
        this.signOuts = events.subscribe(SignedOut.class, ignored -> stopAll());
    }

    @Override
    public Availability availability() {
        return Availability.ready(SampleNetwork.CAPTURE_DRIVER);
    }

    @Override
    public List<CaptureInterface> interfaces() {
        return List.of(
                new CaptureInterface(SampleNetwork.WIFI_ID, SampleNetwork.WIFI_NAME, SampleNetwork.WIFI_DESCRIPTION,
                        List.of(SampleNetwork.THIS_COMPUTER, SampleNetwork.THIS_UNIQUE_LOCAL, SampleNetwork.THIS_LINK_LOCAL),
                        SampleNetwork.THIS_MAC, false, true, true),
                new CaptureInterface(SampleNetwork.ETHERNET_ID, SampleNetwork.ETHERNET_NAME,
                        SampleNetwork.ETHERNET_DESCRIPTION, List.of(), SampleNetwork.ETHERNET_MAC, false, false, false),
                new CaptureInterface(SampleNetwork.VIRTUAL_ID, SampleNetwork.VIRTUAL_NAME,
                        SampleNetwork.VIRTUAL_DESCRIPTION, List.of(SampleNetwork.VIRTUAL_ADDRESS, "fe80::215:5dff:fe3b:7a01"),
                        SampleNetwork.VIRTUAL_MAC, false, true, false),
                new CaptureInterface(SampleNetwork.LOOPBACK_ID, SampleNetwork.LOOPBACK_NAME,
                        SampleNetwork.LOOPBACK_DESCRIPTION, List.of("127.0.0.1", "::1"), null, true, true, false));
    }

    @Override
    public AutoCloseable watchActivity(Consumer<List<InterfaceActivity>> listener) {
        Objects.requireNonNull(listener);
        SplittableRandom random = new SplittableRandom(7);
        double[] wifi = {150, 105_000};
        Runnable report = () -> {
            wifi[0] = Math.clamp(wifi[0] + random.nextDouble(-25, 25), 60, 260);
            wifi[1] = Math.clamp(wifi[1] + random.nextDouble(-30_000, 30_000), 20_000, 400_000);
            List<InterfaceActivity> activity = List.of(
                    new InterfaceActivity(SampleNetwork.WIFI_ID, round(wifi[0]), round(wifi[1])),
                    new InterfaceActivity(SampleNetwork.ETHERNET_ID, 0, 0),
                    new InterfaceActivity(SampleNetwork.VIRTUAL_ID, round(random.nextDouble(0, 0.6)),
                            round(random.nextDouble(0, 70))),
                    new InterfaceActivity(SampleNetwork.LOOPBACK_ID, round(8 + random.nextDouble(0, 9)),
                            round(2_000 + random.nextDouble(0, 3_000))));
            try {
                listener.accept(activity);
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Activity listener failed", e);
            }
        };
        SampleTime.Handle first = time.schedule(Duration.ZERO, report);
        SampleTime.Handle repeated = time.every(Duration.ofSeconds(1), report);
        return () -> {
            first.cancel();
            repeated.cancel();
        };
    }

    @Override
    public Optional<FilterProblem> checkCaptureFilter(String captureFilter) {
        try {
            CaptureFilter.parse(captureFilter);
            return Optional.empty();
        } catch (CaptureFilter.FilterException e) {
            return Optional.of(e.problem());
        }
    }

    @Override
    public Optional<FilterProblem> checkDisplayFilter(String displayFilter) {
        try {
            DisplayFilter.parse(displayFilter);
            return Optional.empty();
        } catch (DisplayFilter.FilterException e) {
            return Optional.of(e.problem());
        }
    }

    @Override
    public List<FilterField> displayFilterFields() {
        return FilterFields.published();
    }

    @Override
    public String hostFilter(String address) {
        String text = address == null ? "" : address.trim();
        if (Ipv4.isAddress(text)) {
            return "ip.addr == " + text;
        }
        String ipv6 = Ipv6.canonical(text);
        if (ipv6 != null) {
            return "ipv6.addr == " + ipv6;
        }
        String mac = Mac.canonical(text);
        if (mac != null) {
            return "eth.addr == " + mac.toLowerCase(Locale.ROOT);
        }
        return "ip.addr == " + text;
    }

    @Override
    public CaptureSession start(CaptureOptions options, CaptureListener listener) throws CaptureException {
        Objects.requireNonNull(options);
        Optional<Session> session = accounts.current();
        if (session.isEmpty() || !session.get().user().authorizedUseAcknowledged()) {
            throw new CaptureException(Kind.NOT_ACKNOWLEDGED,
                    "Capturing needs your confirmation that you may watch this network.",
                    "Confirm the authorised-use notice first; it opens from the account menu.");
        }
        CaptureInterface adapter = interfaces().stream()
                .filter(candidate -> candidate.id().equals(options.interfaceId()))
                .findFirst()
                .orElseThrow(() -> new CaptureException(Kind.INTERFACE_NOT_FOUND,
                        "The adapter to capture on is not there any more.",
                        "Pick an adapter from the list; it may have been unplugged."));
        CaptureFilter filter;
        try {
            filter = CaptureFilter.parse(options.captureFilter());
        } catch (CaptureFilter.FilterException e) {
            throw new CaptureException(Kind.INVALID_CAPTURE_FILTER, e.getMessage(),
                    "Capture filters read like \"tcp port 443\" or \"host 192.168.1.10\".");
        }
        SampleTraffic.Profile profile = switch (adapter.id()) {
            case SampleNetwork.WIFI_ID -> SampleTraffic.Profile.EVERYDAY;
            case SampleNetwork.VIRTUAL_ID -> SampleTraffic.Profile.VIRTUAL;
            default -> null;
        };
        SampleCaptureSession started = SampleCaptureSession.live(adapter.name(), options, filter, profile,
                seeds.getAndIncrement(), listener, events, time, sessions::remove);
        sessions.add(started);
        return started;
    }

    @Override
    public CaptureSession open(Path file, CaptureListener listener) throws CaptureException {
        Objects.requireNonNull(file);
        List<PcapFiles.Packet> packets = null;
        if (Files.isRegularFile(file) && Files.isReadable(file)) {
            try {
                packets = PcapFiles.read(file);
            } catch (IOException | RuntimeException notAPcap) {
                LOG.log(Level.DEBUG, "Serving the sample capture instead of " + file + ": " + notAPcap.getMessage());
            }
        }
        if (packets == null || packets.isEmpty()) {
            long recorded = time.nowNanos() - Duration.ofHours(26).plusMinutes(17).toNanos();
            packets = SampleCaptures.samplePackets(recorded);
        }
        SampleCaptureSession opened = SampleCaptureSession.file(file, packets, listener, events, time,
                sessions::remove);
        sessions.add(opened);
        return opened;
    }

    /** Sessions that are open now. */
    List<SampleCaptureSession> sessions() {
        return new ArrayList<>(sessions);
    }

    private void stopAll() {
        for (SampleCaptureSession session : sessions) {
            if (session.running() && session.live()) {
                time.execute(session::stop);
            }
        }
    }

    @Override
    public void close() {
        signOuts.close();
        for (SampleCaptureSession session : sessions) {
            session.close();
        }
    }

    private static double round(double value) {
        return Math.round(value * 10) / 10.0;
    }
}
