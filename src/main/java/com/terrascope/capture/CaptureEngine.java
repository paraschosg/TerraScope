package com.terrascope.capture;

import com.terrascope.capture.dissect.Dissector;
import com.terrascope.capture.filter.DisplayFilter;
import com.terrascope.capture.filter.Vocabulary;
import com.terrascope.capture.pcap.PcapReader;
import com.terrascope.capture.store.Packets;
import com.terrascope.capture.store.RawPacket;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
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
import com.terrascope.service.SettingsService;

import java.io.IOException;
import java.lang.System.Logger;
import java.lang.System.Logger.Level;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import java.util.function.Consumer;

/**
 * The capture service. Live sessions need the driver and an account that acknowledged the
 * authorised-use notice; opened files need neither. Every running session is stopped when the
 * user signs out.
 */
final class CaptureEngine implements CaptureService, AutoCloseable {

    private static final Logger LOG = System.getLogger(CaptureEngine.class.getName());
    /** Packets an opened file keeps at most; the rest is left unread. */
    static final int FILE_PACKET_LIMIT = 5_000_000;
    static final String WORKING_FILE_SUFFIX = ".packets";
    private static final long CLOSE_WAIT_MILLIS = 15_000;

    private final AppPaths paths;
    private final EventBus events;
    private final AccountService accounts;
    private final SettingsService settings;
    private final CaptureDriver driver;
    private final Clock clock;
    private final Set<PacketSession> sessions = ConcurrentHashMap.newKeySet();
    private final Set<ActivityWatch> watches = ConcurrentHashMap.newKeySet();
    private final Subscription signedOut;
    private volatile boolean closed;

    CaptureEngine(AppPaths paths, EventBus events, AccountService accounts, SettingsService settings,
                  CaptureDriver driver, Clock clock) {
        this.paths = paths;
        this.events = events;
        this.accounts = accounts;
        this.settings = settings;
        this.driver = driver;
        this.clock = clock;
        deleteLeftovers(paths.captures());
        this.signedOut = events.subscribe(Events.SignedOut.class, event -> stopAllInBackground());
    }

    /** Working files of a previous run that ended without cleaning up (they are never in use by now). */
    private static void deleteLeftovers(Path folder) {
        try (DirectoryStream<Path> files = Files.newDirectoryStream(folder,
                "{*" + WORKING_FILE_SUFFIX + ",import-*.pcapng}")) {
            for (Path file : files) {
                try {
                    Files.deleteIfExists(file);
                } catch (IOException inUse) {
                    LOG.log(Level.DEBUG, "Working file in use, left alone: " + file);
                }
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "Cannot clean the capture working folder " + folder, e);
        }
    }

    private void stopAllInBackground() {
        for (PacketSession session : sessions) {
            if (session.running()) {
                Threads.io().execute(session::stop);
            }
        }
    }

    @Override
    public Availability availability() {
        return driver.availability();
    }

    @Override
    public List<CaptureInterface> interfaces() throws CaptureException {
        return driver.interfaces();
    }

    @Override
    public AutoCloseable watchActivity(Consumer<List<InterfaceActivity>> listener) throws CaptureException {
        Objects.requireNonNull(listener);
        ActivityWatch watch = new ActivityWatch(driver, driver.interfaces(), listener);
        watches.add(watch);
        return () -> {
            watches.remove(watch);
            watch.close();
        };
    }

    @Override
    public Optional<FilterProblem> checkCaptureFilter(String captureFilter) {
        return driver.checkFilter(captureFilter);
    }

    @Override
    public Optional<FilterProblem> checkDisplayFilter(String displayFilter) {
        return DisplayFilter.check(displayFilter);
    }

    @Override
    public List<FilterField> displayFilterFields() {
        return Vocabulary.fields();
    }

    @Override
    public String hostFilter(String address) {
        return Vocabulary.hostFilter(address);
    }

    @Override
    public CaptureSession start(CaptureOptions options, CaptureListener listener) throws CaptureException {
        Objects.requireNonNull(options, "options");
        requireOpen();
        Optional<Session> session = accounts.current();
        if (session.isEmpty() || !session.get().user().authorizedUseAcknowledged()) {
            throw new CaptureException(Kind.NOT_ACKNOWLEDGED, "Capturing needs your confirmation first",
                    "Confirm that you only capture on networks you own or are allowed to test.");
        }
        Availability availability = driver.availability();
        if (!availability.available()) {
            throw new CaptureException(Kind.DRIVER_MISSING, availability.title(), availability.advice());
        }
        long limit = Math.min(options.maxPackets(), settings.current().maxPacketsPerCapture());
        String name = interfaceName(options.interfaceId());
        CaptureDriver.LiveHandle handle = driver.open(options);
        String id = UUID.randomUUID().toString();
        Packets packets;
        try {
            packets = Packets.create(workingFile(id), handle.linkType(), (int) limit);
        } catch (IOException | RuntimeException e) {
            handle.close();
            throw new CaptureException(Kind.FAILED, "The working file could not be created: " + e.getMessage(),
                    "Check that there is free disk space in " + paths.captures() + ".", e);
        }
        LiveSource source = new LiveSource(handle, "terrascope-capture-" + id.substring(0, 8));
        return begin(new PacketSession(id, name, options, null, packets, source, listener, events,
                clock, sessions::remove));
    }

    private String interfaceName(String id) {
        try {
            for (CaptureInterface adapter : driver.interfaces()) {
                if (adapter.id().equals(id)) {
                    return adapter.name();
                }
            }
        } catch (CaptureException e) {
            LOG.log(Level.DEBUG, "Adapter names unavailable", e);
        }
        return id;
    }

    @Override
    public CaptureSession open(Path file, CaptureListener listener) throws CaptureException {
        Objects.requireNonNull(file, "file");
        requireOpen();
        FileSource source = fileSource(file);
        String id = UUID.randomUUID().toString();
        Packets packets;
        try {
            packets = Packets.create(workingFile(id), source.linkType(), FILE_PACKET_LIMIT);
        } catch (IOException | RuntimeException e) {
            source.close();
            throw new CaptureException(Kind.FAILED, "The working file could not be created: " + e.getMessage(),
                    "Check that there is free disk space in " + paths.captures() + ".", e);
        }
        Path name = file.getFileName();
        return begin(new PacketSession(id, name == null ? file.toString() : name.toString(), null,
                file.toAbsolutePath().normalize(), packets, source, listener, events, clock, sessions::remove));
    }

    private FileSource fileSource(Path file) throws CaptureException {
        try {
            if (Files.isDirectory(file)) {
                throw unreadable(file + " is a folder, not a capture file", null);
            }
            return switch (PcapReader.formatOf(file)) {
                case EMPTY -> throw unreadable("The file is empty", null);
                case UNKNOWN -> throw unreadable("The file is not a pcap or pcapng capture file", null);
                case PCAP -> {
                    PcapReader reader = PcapReader.open(file);
                    yield new FileSource(new FileSource.Records() {
                        @Override
                        public RawPacket next() throws IOException {
                            return reader.next();
                        }

                        @Override
                        public void close() {
                            try {
                                reader.close();
                            } catch (IOException ignored) {
                                // Nothing was written; closing a reader cannot lose data.
                            }
                        }
                    }, reader.linkType());
                }
                case PCAPNG -> {
                    CaptureDriver.OfflineHandle handle;
                    try {
                        handle = driver.openOffline(file, paths.captures());
                    } catch (IOException e) {
                        throw new CaptureException(Kind.FILE_NOT_READABLE, "The pcapng file could not be opened: "
                                + e.getMessage(), "Install Npcap, or save the capture as .pcap in Wireshark.", e);
                    }
                    yield new FileSource(new FileSource.Records() {
                        @Override
                        public RawPacket next() throws IOException {
                            return handle.next();
                        }

                        @Override
                        public void close() {
                            handle.close();
                        }
                    }, handle.linkType());
                }
            };
        } catch (NoSuchFileException e) {
            throw unreadable("The file " + file + " does not exist", e);
        } catch (IOException e) {
            throw unreadable("The file could not be read: " + e.getMessage(), e);
        }
    }

    private static CaptureException unreadable(String message, Throwable cause) {
        return new CaptureException(Kind.FILE_NOT_READABLE, message,
                "Choose a .pcap or .pcapng file, for example one saved by Wireshark or TerraScope.", cause);
    }

    private Path workingFile(String id) {
        return paths.captures().resolve(id + WORKING_FILE_SUFFIX);
    }

    private CaptureSession begin(PacketSession session) {
        if (!Dissector.supports(session.store().linkType())) {
            LOG.log(Level.INFO, "Packets of link type " + session.store().linkType() + " are shown undecoded");
        }
        sessions.add(session);
        session.begin();
        session.handOver();
        return session;
    }

    private void requireOpen() throws CaptureException {
        if (closed) {
            throw new CaptureException(Kind.FAILED, "The capture service has been shut down", "");
        }
    }

    /** Stops and releases every session and activity watch, waiting until the working files are gone. */
    @Override
    public void close() {
        closed = true;
        signedOut.close();
        for (ActivityWatch watch : watches) {
            watch.close();
        }
        watches.clear();
        for (PacketSession session : sessions) {
            session.closeAndWait(CLOSE_WAIT_MILLIS);
        }
        sessions.clear();
    }

    /** Sessions not yet closed, for tests. */
    Set<PacketSession> sessions() {
        return Set.copyOf(sessions);
    }
}
