package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.model.scan.Host;
import com.terrascope.model.scan.PortState;
import com.terrascope.model.scan.ScanEngineKind;
import com.terrascope.model.scan.ScanProfile;
import com.terrascope.model.scan.ScanRequest;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.scan.ScanState;
import com.terrascope.model.scan.ScanTiming;
import com.terrascope.service.ScanJob;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Assumptions;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.condition.EnabledIfSystemProperty;

import java.time.Duration;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The real module driving the nmap installed on this computer, against listeners on 127.0.0.1.
 * Opt-in: {@code -Dterrascope.it=true}.
 */
@EnabledIfSystemProperty(named = "terrascope.it", matches = "true")
class NmapEndToEndTest {

    private final EventBus events = new EventBus();
    private final LoopbackServices services = new LoopbackServices();
    private ScanModule module;

    @BeforeEach
    void startModule() {
        module = ScanModule.create(events, TestAccounts.acknowledged(), new TestSettings());
        Assumptions.assumeTrue(module.scans().availability(ScanEngineKind.NMAP).available(), "nmap is not installed");
    }

    @AfterEach
    void closeEverything() {
        module.close();
        services.close();
        events.close();
    }

    private static List<ProcessHandle> nmapsAlive() {
        return ProcessHandle.current().descendants().filter(ProcessHandle::isAlive)
                .filter(handle -> handle.info().command().orElse("").toLowerCase(Locale.ROOT).endsWith("nmap.exe"))
                .toList();
    }

    @Test
    void connectAndVersionScanOfLoopbackListeners() throws Exception {
        int ssh = services.banner("SSH-2.0-OpenSSH_9.6p1 Ubuntu-3ubuntu13.5\r\n");
        int web = services.http("nginx/1.24.0", "Test page");
        int closed = LoopbackServices.closedPort();
        ScanRequest request = new ScanRequest("127.0.0.1", ssh + "," + web + "," + closed, ScanProfile.CUSTOM,
                ScanEngineKind.NMAP, true, true, true, false, ScanTiming.NORMAL, List.of(), false);
        RecordingListener listener = new RecordingListener();
        module.scans().start(request, listener);
        ScanResult result = listener.awaitFinished(Duration.ofMinutes(3));
        assertEquals(ScanState.COMPLETED, result.state(), String.valueOf(result.error()));
        Host host = result.hosts().getFirst();
        assertEquals("nmap", host.engine());
        assertEquals(PortState.OPEN, host.ports().stream().filter(p -> p.port() == ssh).findFirst().orElseThrow().state());
        assertEquals("ssh", host.ports().stream().filter(p -> p.port() == ssh).findFirst().orElseThrow().service().name());
        assertEquals(PortState.CLOSED,
                host.ports().stream().filter(p -> p.port() == closed).findFirst().map(p -> p.state())
                        .orElse(host.otherPorts().isEmpty() ? PortState.UNKNOWN : host.otherPorts().getFirst().state()));
        assertTrue(result.engineVersion().startsWith("Nmap "));
        assertTrue(nmapsAlive().isEmpty());
    }

    @Test
    void cancellingLeavesNoNmapBehind() throws Exception {
        ScanRequest request = new ScanRequest("127.0.0.1", "1-65535", ScanProfile.CUSTOM, ScanEngineKind.NMAP, false,
                true, true, false, ScanTiming.POLITE, List.of(), false);
        RecordingListener listener = new RecordingListener();
        ScanJob job = module.scans().start(request, listener);
        long deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(20);
        while (nmapsAlive().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(!nmapsAlive().isEmpty(), "nmap was started");
        job.cancel();
        assertEquals(ScanState.CANCELLED, listener.awaitFinished(Duration.ofSeconds(30)).state());
        deadline = System.nanoTime() + TimeUnit.SECONDS.toNanos(5);
        while (!nmapsAlive().isEmpty() && System.nanoTime() < deadline) {
            Thread.sleep(20);
        }
        assertTrue(nmapsAlive().isEmpty(), "no nmap.exe survives a cancelled job");
    }
}
