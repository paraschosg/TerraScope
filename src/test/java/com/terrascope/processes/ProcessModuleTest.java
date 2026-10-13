package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;
import com.terrascope.model.process.ProcessDetails;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.model.process.SignatureCheck;
import com.terrascope.service.ProcessException;
import com.terrascope.service.ProcessService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;

import static com.terrascope.processes.Samples.process;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class ProcessModuleTest {

    @TempDir
    Path folder;

    private final List<Long> terminated = new CopyOnWriteArrayList<>();
    private boolean refuse;
    private String signatureJson = "";
    private ProcessModule module;

    private final List<RawProcess> running = List.of(
            process(4, "System", 0, 0, 0, 0, 100),
            process(800, "lsass.exe", 0, 0, 0, 0, 100),
            process(6100, "chrome.exe", 0, 0, 0, 0, 100),
            process(7000, "terrascope.exe", 0, 0, 0, 0, 100));

    private final Host host = new Host() {
        public List<RawProcess> processes() {
            return running;
        }

        public List<NetConnection> sockets() {
            return List.of(new NetConnection("TCP", "10.0.0.2", 50000, "1.2.3.4", 443, "Established", 6100),
                    new NetConnection("TCP", "0.0.0.0", 9222, "", 0, NetConnection.LISTENING, 6100),
                    new NetConnection("TCP", "0.0.0.0", 445, "", 0, NetConnection.LISTENING, 4));
        }

        public RawSample.Image image(long pid) {
            return new RawSample.Image("C:\\Chrome\\chrome.exe", "Google Chrome", "Google LLC", "Google Chrome", "129.0");
        }

        public boolean terminate(long pid) {
            if (refuse) {
                return false;
            }
            terminated.add(pid);
            return true;
        }

        public void showInExplorer(String path) {
        }

        public String signature(String path) {
            return signatureJson;
        }
    };

    private ProcessService service(Probe probe) {
        module = ProcessModule.of(() -> probe, host, Duration.ofMillis(20), 7000);
        return module.processes();
    }

    @AfterEach
    void close() {
        if (module != null) {
            module.close();
        }
    }

    /** Readings one second apart; chrome gains 1 000 000 units (5 % of two processors) each time. */
    private static Probe counting(AtomicInteger reads, AtomicInteger closed) {
        return new Probe() {
            public RawSample read() {
                int n = reads.getAndIncrement();
                return Samples.sample(n, List.of(process(6100, "chrome.exe", n * 1_000_000L, 100, 100, 0, 10)),
                        n * 10_000_000L, n * 10_000_000L, List.of(), Map.of());
            }

            public RawSample.Image image(long pid) {
                return RawSample.Image.UNKNOWN;
            }

            public void close() {
                closed.incrementAndGet();
            }
        };
    }

    @Test
    void aMonitorDeliversSnapshotsUntilClosed() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        AtomicInteger closed = new AtomicInteger();
        ProcessService service = service(counting(reads, closed));
        List<ProcessSnapshot> snapshots = new CopyOnWriteArrayList<>();
        CountDownLatch three = new CountDownLatch(3);
        ProcessService.Monitor monitor = service.monitor(s -> {
            snapshots.add(s);
            three.countDown();
        });
        assertTrue(three.await(5, TimeUnit.SECONDS));
        monitor.close();
        monitor.close();
        int after = snapshots.size();
        Thread.sleep(100);
        assertEquals(after, snapshots.size(), "nothing after close");
        assertEquals(1, closed.get(), "the probe is closed once");
        assertEquals(0.05, snapshots.getFirst().processes().getFirst().cpu(), 1e-9);
        assertEquals(0.5, snapshots.getFirst().performance().cpu(), 1e-9);
    }

    @Test
    void aFailingReadingStopsTheMonitorAndSaysSo() throws Exception {
        AtomicInteger reads = new AtomicInteger();
        Probe failing = new Probe() {
            public RawSample read() {
                if (reads.getAndIncrement() > 0) {
                    throw new IllegalStateException("boom");
                }
                return Samples.sample(0, List.of(), 0, 0, List.of(), Map.of());
            }

            public RawSample.Image image(long pid) {
                return RawSample.Image.UNKNOWN;
            }

            public void close() {
            }
        };
        CountDownLatch failed = new CountDownLatch(1);
        service(failing).monitor(new ProcessService.Listener() {
            public void snapshot(ProcessSnapshot snapshot) {
            }

            public void failed(ProcessException problem) {
                failed.countDown();
            }
        });
        assertTrue(failed.await(5, TimeUnit.SECONDS));
    }

    @Test
    void detailsCarryTheVersionAndOnlyThisProcessesSockets() throws Exception {
        ProcessService service = service(counting(new AtomicInteger(), new AtomicInteger()));
        ProcessDetails details = service.details(6100, started(6100));
        assertEquals("Google LLC", details.company());
        assertEquals("129.0", details.version());
        assertEquals(2, details.connections().size());
        assertTrue(details.connections().getFirst().listening(), "listening sockets first");
    }

    @Test
    void endingRefusesWindowsTerraScopeAndReusedIds() throws Exception {
        ProcessService service = service(counting(new AtomicInteger(), new AtomicInteger()));
        assertEquals(ProcessException.Kind.PROTECTED, assertThrows(ProcessException.class,
                () -> service.end(4, started(4))).kind());
        assertEquals(ProcessException.Kind.PROTECTED, assertThrows(ProcessException.class,
                () -> service.end(800, started(800))).kind(), "lsass.exe would crash Windows");
        assertEquals(ProcessException.Kind.PROTECTED, assertThrows(ProcessException.class,
                () -> service.end(7000, started(7000))).kind(), "TerraScope itself");
        assertEquals(ProcessException.Kind.GONE, assertThrows(ProcessException.class,
                () -> service.end(6100, started(6100).plusSeconds(60))).kind(), "the id now belongs to another process");
        assertEquals(ProcessException.Kind.GONE, assertThrows(ProcessException.class,
                () -> service.end(9999, Instant.EPOCH)).kind());
        assertTrue(terminated.isEmpty());
        service.end(6100, started(6100));
        assertEquals(List.of(6100L), terminated);
        refuse = true;
        assertEquals(ProcessException.Kind.ACCESS_DENIED, assertThrows(ProcessException.class,
                () -> service.end(6100, started(6100))).kind());
    }

    @Test
    void signatures() throws Exception {
        ProcessService service = service(counting(new AtomicInteger(), new AtomicInteger()));
        Path exe = Files.writeString(folder.resolve("a.exe"), "MZ");
        signatureJson = "{\"status\":\"Valid\",\"signer\":\"Microsoft Windows\"}";
        assertEquals("Signed by Microsoft Windows", service.signature(exe.toString()).text());
        signatureJson = "{\"status\":\"NotSigned\",\"signer\":\"\"}";
        assertEquals(SignatureCheck.Status.NOT_SIGNED, service.signature(exe.toString()).status());
        signatureJson = "{\"status\":\"HashMismatch\",\"signer\":\"Evil Corp\"}";
        assertEquals("Signature not valid (claims Evil Corp)", service.signature(exe.toString()).text());
        signatureJson = "";
        assertEquals(SignatureCheck.Status.UNKNOWN, service.signature(exe.toString()).status());
        assertEquals(ProcessException.Kind.GONE, assertThrows(ProcessException.class,
                () -> service.signature(folder.resolve("missing.exe").toString())).kind());
    }

    @Test
    void anUnavailableComputerSaysSoEverywhere() {
        ProcessService absent = ProcessService.absent();
        assertTrue(!absent.availability().available());
        assertThrows(ProcessException.class, () -> absent.monitor(s -> {
        }));
        assertThrows(ProcessException.class, () -> absent.end(1, Instant.EPOCH));
    }

    private static Instant started(long pid) {
        return Instant.ofEpochMilli(process(pid, "", 0, 0, 0, 0, 0).startedMillis());
    }
}
