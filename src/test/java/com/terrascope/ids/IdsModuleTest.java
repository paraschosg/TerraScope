package com.terrascope.ids;

import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.core.EventBus;
import com.terrascope.model.capture.CaptureStopReason;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.model.ids.IdsStats;
import com.terrascope.model.ids.RuleSet;
import com.terrascope.service.IdsException;
import com.terrascope.service.IdsService;
import com.terrascope.service.NetworkInfoService;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdsModuleTest {

    @TempDir
    Path home;

    private final FakeCapture capture = new FakeCapture();
    private final List<IdsAlert> alerts = new CopyOnWriteArrayList<>();
    private final CountDownLatch stopped = new CountDownLatch(1);
    private SampleServices sample;
    private IdsModule module;

    private final IdsService.Listener listener = new IdsService.Listener() {
        public void alert(IdsAlert alert) {
            alerts.add(alert);
        }

        public void stopped(IdsException problem) {
            stopped.countDown();
        }
    };

    @BeforeEach
    void open() {
        sample = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
        NetworkInfoService network = sample.context(new com.terrascope.core.AppPaths(home)).network();
        module = IdsModule.of(capture, network, home.resolve("ids"), Clock.systemUTC());
    }

    @AfterEach
    void close() {
        module.close();
        sample.close();
    }

    private static void await(java.util.function.BooleanSupplier condition) throws InterruptedException {
        long end = System.nanoTime() + 5_000_000_000L;
        while (!condition.getAsBoolean()) {
            if (System.nanoTime() > end) {
                throw new AssertionError("condition not reached");
            }
            Thread.sleep(10);
        }
    }

    @Test
    void watchingInspectsLivePacketsAndStops() throws Exception {
        IdsService ids = module.ids();
        IdsService.Session session = ids.watch("wifi", listener);
        assertEquals(1024, capture.started.getFirst().snapLength(), "only the head of each packet");
        assertThrows(IdsException.class, () -> ids.watch("wifi", listener), "one session at a time");
        FakeCapture.Session live = capture.last();
        live.add(Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 21, 0x18, "PASS swordfish\r\n"), 1_000_000_000L);
        live.add(Frames.tcp("192.168.1.42", 51000, "203.0.113.5", 3389, 0x02, ""), 1_000_000_001L);
        live.deliver();
        await(() -> alerts.size() >= 1);
        session.stop();
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        assertFalse(session.running());
        assertTrue(live.closed, "the capture is released");
        IdsStats stats = session.stats();
        assertEquals(2, stats.packets());
        assertEquals(stats.alerts(), session.alerts().size());
        assertTrue(session.alerts().stream().noneMatch(a -> a.evidence().contains("swordfish")));
        assertTrue(ids.current().isPresent());
    }

    @Test
    void aLiveSessionRollsOverAtItsLimit() throws Exception {
        IdsService.Session session = module.ids().watch("wifi", listener);
        FakeCapture.Session first = capture.last();
        first.add(Frames.tcp("192.168.1.42", 51000, "10.0.0.5", 80, 0x02, ""), 1);
        first.end(CaptureStopReason.LIMIT_REACHED);
        await(() -> capture.sessions.size() == 2);
        await(() -> first.closed);
        FakeCapture.Session second = capture.last();
        second.add(Frames.tcp("192.168.1.42", 51001, "10.0.0.5", 80, 0x02, ""), 2);
        second.deliver();
        await(() -> session.stats().packets() == 2);
        assertTrue(session.running(), "still watching after the roll-over");
        session.stop();
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
    }

    @Test
    void aFileIsAnalysedToTheEnd() throws Exception {
        Path pcap = Files.writeString(home.resolve("traffic.pcap"), "not really read by the fake");
        IdsService.Session session = module.ids().analyze(pcap, listener);
        FakeCapture.Session file = capture.last();
        String eicar = "X5O!P%@AP[4\\PZX54(P^)7CC)7}$EICAR-STANDARD-ANTIVIRUS-TEST-FILE!$H+H*";
        file.add(Frames.tcp("93.184.216.34", 80, "192.168.1.42", 51600, 0x18, "HTTP/1.1 200 OK\r\n\r\n" + eicar), 5);
        file.end(CaptureStopReason.END_OF_FILE);
        assertTrue(stopped.await(5, TimeUnit.SECONDS));
        assertEquals(List.of(8_000_001L), session.alerts().stream().map(IdsAlert::sid).toList());
        assertEquals("traffic.pcap", session.stats().source());
        assertFalse(session.stats().live());
    }

    @Test
    void ruleSetsCanBeImportedSwitchedAndRemoved() throws Exception {
        IdsService ids = module.ids();
        assertEquals(List.of("builtin"), ids.ruleSets().stream().map(RuleSet::id).toList());
        Path file = Files.writeString(home.resolve("my.rules"), """
                # comment
                alert tcp any any -> any any (msg:"Mine"; content:"zzz-marker"; sid:1000001; rev:1;)
                alert tcp any any -> any any (msg:"Bad"; content:"x"; byte_jump:4,0; sid:1000002; rev:1;)
                alert tcp any any -> any any (msg:"Continued"; \\
                    content:"yyy-marker"; sid:1000003; rev:1;)
                """);
        RuleSet imported = ids.importRules(file);
        assertEquals(2, imported.rules());
        assertEquals(1, imported.skippedCount());
        assertEquals(1000002, imported.skipped().getFirst().sid());
        assertTrue(Files.exists(home.resolve("ids/rules/my.rules")), "kept with TerraScope's data");
        ids.setRuleSetEnabled("builtin", false);

        IdsModule again = IdsModule.of(capture, sample.context(new com.terrascope.core.AppPaths(home)).network(),
                home.resolve("ids"), Clock.systemUTC());
        List<RuleSet> sets = again.ids().ruleSets();
        assertEquals(2, sets.size(), "imported rules survive a restart");
        assertFalse(sets.getFirst().enabled(), "and so do switches");
        again.ids().removeRuleSet(imported.id());
        assertFalse(Files.exists(home.resolve("ids/rules/my.rules")));
        assertThrows(IdsException.class, () -> again.ids().removeRuleSet("builtin"));
        Path empty = Files.writeString(home.resolve("empty.rules"), "# nothing\n");
        assertEquals(IdsException.Kind.BAD_RULES, assertThrows(IdsException.class, () -> ids.importRules(empty)).kind());
    }

    @Test
    void detectorsCanBeSwitchedOffAndAlertsMuted() {
        IdsService ids = module.ids();
        assertEquals(5, ids.detectors().size());
        assertTrue(ids.detectors().stream().allMatch(d -> d.enabled()));
        ids.setDetectorEnabled("beaconing", false);
        assertFalse(ids.detectors().stream().filter(d -> d.id().equals("beaconing")).findFirst().orElseThrow().enabled());
        ids.mute(8_000_010, true);
        assertTrue(ids.muted(8_000_010));
        ids.mute(8_000_010, false);
        assertFalse(ids.muted(8_000_010));
    }

    @Test
    void homeNetIsWorkedOutFromTheLocalNetwork() {
        assertEquals("192.168.1.0/24", IdsModule.cidr("192.168.1.42", 24));
        assertEquals("10.0.0.0/8", IdsModule.cidr("10.20.30.40", 8));
        assertEquals("172.27.96.0/20", IdsModule.cidr("172.27.96.1", 20));
    }
}
