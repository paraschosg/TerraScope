package com.terrascope.ids;

import com.terrascope.model.Availability;
import com.terrascope.model.capture.CaptureInterface;
import com.terrascope.model.capture.CaptureOptions;
import com.terrascope.model.capture.CaptureStats;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.capture.FilterField;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.InterfaceActivity;
import com.terrascope.model.capture.PacketDetail;
import com.terrascope.model.capture.PacketSummary;
import com.terrascope.service.CaptureAnalysis;
import com.terrascope.service.CaptureException;
import com.terrascope.service.CaptureListener;
import com.terrascope.service.CaptureService;
import com.terrascope.service.CaptureSession;
import com.terrascope.service.PacketStore;
import com.terrascope.service.PacketView;
import com.terrascope.service.PacketViewListener;

import java.nio.file.Path;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Consumer;

/** A capture service whose sessions are fed by the test: frames in, listener calls out. */
final class FakeCapture implements CaptureService {

    final List<Session> sessions = new CopyOnWriteArrayList<>();
    final List<CaptureOptions> started = new CopyOnWriteArrayList<>();

    final class Session implements CaptureSession {
        final CaptureListener listener;
        final boolean live;
        final List<byte[]> frames = new ArrayList<>();
        final List<Long> times = new ArrayList<>();
        volatile boolean running = true;
        volatile boolean closed;

        Session(CaptureListener listener, boolean live) {
            this.listener = listener;
            this.live = live;
        }

        synchronized void add(byte[] frame, long nanos) {
            frames.add(frame);
            times.add(nanos);
        }

        void deliver() {
            listener.onPackets(packets().size());
        }

        void end(CaptureStopReason reason) {
            running = false;
            listener.onStopped(reason, null);
        }

        public String id() {
            return "fake";
        }

        public String sourceName() {
            return "fake";
        }

        public boolean live() {
            return live;
        }

        public Optional<CaptureOptions> options() {
            return Optional.empty();
        }

        public Optional<Path> file() {
            return Optional.empty();
        }

        public Instant startedAt() {
            return Instant.EPOCH;
        }

        public boolean running() {
            return running;
        }

        public void stop() {
            if (running) {
                end(CaptureStopReason.STOPPED_BY_USER);
            }
        }

        public PacketStore packets() {
            return new PacketStore() {
                public int size() {
                    synchronized (Session.this) {
                        return frames.size();
                    }
                }

                public PacketSummary summary(int index) {
                    throw new UnsupportedOperationException("the IDS must not build summaries");
                }

                public long timestampNanos(int index) {
                    synchronized (Session.this) {
                        return times.get(index);
                    }
                }

                public byte[] bytes(int index) {
                    synchronized (Session.this) {
                        return frames.get(index).clone();
                    }
                }

                public PacketDetail detail(int index) {
                    throw new UnsupportedOperationException();
                }

                public PacketView view(String displayFilter, PacketViewListener listener) {
                    throw new UnsupportedOperationException();
                }
            };
        }

        public CaptureStats stats() {
            return CaptureStats.none();
        }

        public CaptureAnalysis analysis() {
            throw new UnsupportedOperationException();
        }

        public int saveAs(Path file, String displayFilter) {
            throw new UnsupportedOperationException();
        }

        public void close() {
            closed = true;
        }
    }

    public Availability availability() {
        return Availability.ready("Fake");
    }

    public List<CaptureInterface> interfaces() {
        return List.of(new CaptureInterface("wifi", "Wi-Fi", "Fake Wi-Fi", List.of("192.168.1.42"), Frames.MAC_A, false,
                true, true));
    }

    public AutoCloseable watchActivity(Consumer<List<InterfaceActivity>> listener) {
        return () -> {
        };
    }

    public Optional<FilterProblem> checkCaptureFilter(String captureFilter) {
        return Optional.empty();
    }

    public Optional<FilterProblem> checkDisplayFilter(String displayFilter) {
        return Optional.empty();
    }

    public List<FilterField> displayFilterFields() {
        return List.of();
    }

    public String hostFilter(String address) {
        return "";
    }

    public CaptureSession start(CaptureOptions options, CaptureListener listener) throws CaptureException {
        started.add(options);
        Session s = new Session(listener, true);
        sessions.add(s);
        return s;
    }

    public CaptureSession open(Path file, CaptureListener listener) {
        Session s = new Session(listener, false);
        sessions.add(s);
        return s;
    }

    Session last() {
        return sessions.getLast();
    }
}
