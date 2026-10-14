package com.terrascope.ui.ids;

import com.terrascope.core.AppContext;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.ids.IdsAlert;
import com.terrascope.ui.history.ScreenFixture;
import com.terrascope.ui.shell.Command;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.ViewIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class IdsViewTest {

    @TempDir
    Path home;

    private ScreenFixture f;
    private IdsView view;

    @BeforeEach
    void setUp() {
        f = new ScreenFixture(home);
        view = FxToolkit.call(() -> {
            MainShell shell = new MainShell(f.app, Clock.fixed(SampleTime.REFERENCE, ZoneOffset.UTC), List.of());
            IdsView v = new IdsView(shell.ui());
            v.onShown();
            return v;
        });
        f.settle();
    }

    @AfterEach
    void tearDown() {
        FxToolkit.run(view::dispose);
        f.close();
    }

    private List<IdsAlert> shown() {
        return FxToolkit.call(view::shownAlerts);
    }

    private void watchUntil(int alerts) {
        FxToolkit.run(view::start);
        f.await(() -> view.session() != null);
        for (int i = 0; i < 20 && shown().size() < alerts; i++) {
            f.time.advance(Duration.ofSeconds(1));
            f.settle();
        }
    }

    @Test
    void watchingFillsTheAlertsMostSevereFirst() {
        watchUntil(8);
        List<IdsAlert> alerts = shown();
        assertEquals(8, alerts.size());
        assertEquals(IdsAlert.Severity.HIGH, alerts.getFirst().severity(), "sorted by severity");
        assertTrue(FxToolkit.call(() -> view.session().running()));
        assertEquals(ViewIds.IDS, view.id());
    }

    @Test
    void filtersAndSearch() {
        watchUntil(8);
        FxToolkit.run(() -> view.severity(IdsView.Filter.MEDIUM));
        assertTrue(shown().stream().allMatch(a -> a.severity() == IdsAlert.Severity.MEDIUM));
        assertFalse(shown().isEmpty());
        FxToolkit.run(() -> {
            view.severity(IdsView.Filter.ALL);
            view.search("8000010");
        });
        assertEquals(List.of("Password sent in plain text (FTP)"), shown().stream().map(IdsAlert::signature).toList());
        FxToolkit.run(() -> view.search("192.168.1.70"));
        assertTrue(shown().stream().allMatch(a -> a.source().contains("192.168.1.70") || a.destination().contains("192.168.1.70")));
    }

    @Test
    void theDrawerShowsMaskedEvidenceAndTheRule() {
        watchUntil(8);
        IdsAlert ftp = shown().stream().filter(a -> a.sid() == 8_000_010).findFirst().orElseThrow();
        FxToolkit.run(() -> view.select(ftp.key()));
        assertTrue(FxToolkit.call(view::drawerOpen));
        List<String> texts = FxToolkit.call(view::detailTexts);
        assertTrue(texts.contains("USER alex\nPASS ••••••"), texts.toString());
        assertTrue(texts.stream().anyMatch(t -> t.startsWith("alert tcp $HOME_NET any -> any 21")));
        assertTrue(texts.contains("Mute this alert"));
        assertTrue(FxToolkit.call(() -> view.handle(Command.CLOSE)));
        assertNull(FxToolkit.call(view::selectedKey));
    }

    @Test
    void stoppingKeepsTheAlerts() {
        watchUntil(3);
        int before = shown().size();
        FxToolkit.run(view::start);
        f.await(() -> !view.session().running());
        f.time.advance(Duration.ofSeconds(5));
        f.settle();
        assertEquals(before, shown().size(), "no new alerts after stopping, the old ones stay");
    }

    @Test
    void theRulesPageListsSetsAndDetectors() {
        FxToolkit.run(() -> view.page(IdsView.Page.RULES));
        f.await(() -> !view.rulesTexts().isEmpty());
        List<String> texts = FxToolkit.call(view::rulesTexts);
        assertTrue(texts.contains("TerraScope rules"), texts.toString());
        assertTrue(texts.contains("emerging-all.rules"));
        assertTrue(texts.contains("ARP spoofing"));
        assertTrue(texts.contains("Rogue DHCP server"));
    }

    @Test
    void exportsCarryEveryAlert() {
        IdsAlert a = new IdsAlert("k", IdsAlert.Origin.RULE, 1, "Say \"hi\"", "Cat", IdsAlert.Severity.LOW, "TCP",
                "10.0.0.1", 5, "10.0.0.2", 80, Instant.EPOCH, Instant.EPOCH, 3, "e", "r", "");
        assertTrue(IdsView.csv(List.of(a)).contains("\"Say \"\"hi\"\"\""));
        assertTrue(IdsView.json(List.of(a)).contains("\"count\": 3"));
        assertTrue(IdsView.json(List.of(a)).contains("\"source\": \"10.0.0.1:5\""));
    }

    @Test
    void theScreenIsInTheSidebarAfterCapture() {
        List<String> ids = Screen.ALL.stream().map(Screen::id).toList();
        assertEquals(ids.indexOf(ViewIds.CAPTURE) + 1, ids.indexOf(ViewIds.IDS));
        assertEquals(12, ids.size());
        AppContext app = f.app;
        assertTrue(app.ids().availability().available());
    }
}
