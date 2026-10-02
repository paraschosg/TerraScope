package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.dev.FxToolkit;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.MainShell;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AuthorizedUseNoticeTest {

    @TempDir
    Path home;

    private AppContext app;
    private MainShell shell;

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @AfterEach
    void tearDown() {
        if (shell != null) {
            FxToolkit.run(shell::dispose);
        }
        if (app != null) {
            app.close();
        }
    }

    private AuthorizedUseNotice show() {
        // Not started: start() would show the shell's own notice as well.
        shell = FxToolkit.call(() -> {
            MainShell created = new MainShell(app, java.time.Clock.systemDefaultZone(), List.of());
            new javafx.scene.Scene(created.node(), 1440, 900);
            return created;
        });
        return FxToolkit.call(() -> {
            AuthorizedUseNotice notice = new AuthorizedUseNotice(shell.ui());
            notice.showIfNeeded();
            return notice;
        });
    }

    @Test
    void notShownOnceAcknowledged() {
        app = HomeTestSupport.sample(home, true);
        AuthorizedUseNotice notice = show();
        assertFalse(FxToolkit.call(notice::showing));
        assertNull(FxToolkit.call(notice::dialog));
    }

    @Test
    void continueWaitsForTheTickThenRecordsTheAcknowledgement() throws Exception {
        app = HomeTestSupport.sample(home, false);
        HomeTestSupport.signInNewUser(app, "sam", false);
        AuthorizedUseNotice notice = show();
        assertTrue(FxToolkit.call(notice::showing));
        assertTrue(FxToolkit.call(() -> notice.continueButton().isDisabled()));
        FxToolkit.run(() -> notice.checkBox().setSelected(true));
        assertFalse(FxToolkit.call(() -> notice.continueButton().isDisabled()));
        FxToolkit.run(() -> notice.continueButton().fire());
        HomeTestSupport.waitFor(app, () -> !notice.showing());
        assertTrue(app.accounts().current().orElseThrow().user().authorizedUseAcknowledged());
    }

    @Test
    void escapeDoesNotDismissIt() throws Exception {
        app = HomeTestSupport.sample(home, false);
        HomeTestSupport.signInNewUser(app, "sam", false);
        AuthorizedUseNotice notice = show();
        FxToolkit.run(() -> notice.dialog().fireEvent(new KeyEvent(KeyEvent.KEY_PRESSED, "", "", KeyCode.ESCAPE,
                false, false, false, false)));
        HomeTestSupport.settle(app);
        assertTrue(FxToolkit.call(notice::showing));
        assertFalse(app.accounts().current().orElseThrow().user().authorizedUseAcknowledged());
    }

    @Test
    void signOutSignsOut() throws Exception {
        app = HomeTestSupport.sample(home, false);
        HomeTestSupport.signInNewUser(app, "sam", false);
        AuthorizedUseNotice notice = show();
        FxToolkit.run(() -> notice.signOutButton().fire());
        HomeTestSupport.waitFor(app, () -> app.accounts().current().isEmpty());
        assertEquals(true, app.accounts().current().isEmpty());
    }

    @Test
    void wordsAreThoseOfTheDesign() {
        assertEquals("Before you scan", AuthorizedUseNotice.TITLE);
        assertEquals("I will only scan or capture on networks I own or am authorised to test.", AuthorizedUseNotice.CHECK);
    }
}
