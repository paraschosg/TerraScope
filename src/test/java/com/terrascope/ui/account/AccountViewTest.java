package com.terrascope.ui.account;

import com.terrascope.core.AppContext;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.account.UserSettings;
import com.terrascope.ui.auth.HomeTestSupport;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.NavRequest.ShowSettings;
import com.terrascope.ui.shell.NavRequest.ShowSettings.Category;
import com.terrascope.ui.shell.Screen;
import com.terrascope.ui.shell.ViewIds;
import javafx.event.ActionEvent;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.OptionalInt;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertTrue;

class AccountViewTest {

    private static final String T = Formats.THIN;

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

    private AccountView open(Category category) {
        app = HomeTestSupport.sample(home, true);
        shell = HomeTestSupport.shell(app, List.of(
                new Screen(ViewIds.ACCOUNT, "Account & Settings", Icon.SETTINGS, AccountView::new)), ViewIds.ACCOUNT);
        AccountView view = FxToolkit.call(() -> (AccountView) shell.view(ViewIds.ACCOUNT).orElseThrow());
        FxToolkit.run(() -> shell.show(ViewIds.ACCOUNT, new ShowSettings(category)));
        return view;
    }

    // Words -------------------------------------------------------------------------------------

    @Test
    void recordedCountsReadAsTheDesignSays() {
        assertEquals("42 scans, 31 devices, 12 capture summaries and your usage history",
                AccountWords.recorded(new AccountWords.Counts(42, 31, 12)));
        assertEquals("1 scan, 1 device, 1 capture summary and your usage history",
                AccountWords.recorded(new AccountWords.Counts(1, 1, 1)));
        assertTrue(AccountWords.deleteDataText(new AccountWords.Counts(2, 3, 4)).endsWith("This cannot be undone."));
        assertTrue(AccountWords.deleteAccountText("alex", new AccountWords.Counts(2, 3, 4)).contains("\"alex\""));
    }

    @Test
    void confirmationNeedsTheExactWord() {
        assertTrue(AccountWords.confirmed("DELETE"));
        assertTrue(AccountWords.confirmed(" DELETE "));
        assertFalse(AccountWords.confirmed("delete"));
        assertFalse(AccountWords.confirmed(""));
        assertFalse(AccountWords.confirmed(null));
    }

    @Test
    void packetLimitAcceptsGroupedDigitsInRange() {
        assertEquals(OptionalInt.of(1_000_000), AccountWords.packetLimit("1" + T + "000" + T + "000"));
        assertEquals(OptionalInt.of(250_000), AccountWords.packetLimit("250,000"));
        assertEquals(OptionalInt.of(1_000), AccountWords.packetLimit("1000"));
        assertEquals(OptionalInt.empty(), AccountWords.packetLimit("999"));
        assertEquals(OptionalInt.empty(), AccountWords.packetLimit("5000001"));
        assertEquals(OptionalInt.empty(), AccountWords.packetLimit("lots"));
        assertEquals(OptionalInt.empty(), AccountWords.packetLimit("99999999999"));
        assertEquals("Enter a number from 1" + T + "000 to 5" + T + "000" + T + "000.", AccountWords.packetLimitProblem());
    }

    @Test
    void everyCategoryHasItsName() {
        assertEquals("Privacy & recording", AccountWords.label(Category.PRIVACY));
        for (Category category : Category.values()) {
            assertFalse(AccountWords.label(category).isBlank());
        }
    }

    // View --------------------------------------------------------------------------------------

    @Test
    void showSettingsOpensTheCategory() {
        AccountView view = open(Category.ENGINES);
        assertEquals(Category.ENGINES, FxToolkit.call(view::selected));
    }

    @Test
    void switchAppliesAtOnceAndSaysSaved() {
        AccountView view = open(Category.PRIVACY);
        assertTrue(FxToolkit.call(() -> view.switchOf(AccountView.Recording.SCANS).isSelected()));
        FxToolkit.run(() -> view.switchOf(AccountView.Recording.SCANS).setSelected(false));
        HomeTestSupport.waitFor(app, () -> !app.settings().current().recordScans());
        HomeTestSupport.waitFor(app, () -> view.savedNote(Category.PRIVACY).showing());
    }

    @Test
    void terminalCommandsAskFirstAndCancelLeavesThemOff() {
        AccountView view = open(Category.PRIVACY);
        FxToolkit.run(() -> view.switchOf(AccountView.Recording.TERMINAL_COMMANDS).setSelected(true));
        HomeTestSupport.settle(app);
        assertFalse(app.settings().current().recordTerminalCommands());
        assertTrue(FxToolkit.call(() -> shell.dialogs().isOpen()));
        FxToolkit.run(() -> shell.dialogs().closeAll());
        assertFalse(FxToolkit.call(() -> view.switchOf(AccountView.Recording.TERMINAL_COMMANDS).isSelected()));
        assertFalse(app.settings().current().recordTerminalCommands());
    }

    @Test
    void settingsChangedElsewhereShowUp() throws Exception {
        AccountView view = open(Category.APPEARANCE);
        app.settings().update(app.settings().current().toBuilder().reducedMotion(true).maxPacketsPerCapture(5000).build());
        HomeTestSupport.waitFor(app, () -> view.reducedMotionControl().getValue());
        assertEquals("5" + T + "000", FxToolkit.call(() -> view.packetLimitControl().getText()));
    }

    @Test
    void invalidPacketLimitShowsHowToFixIt() {
        AccountView view = open(Category.CAPTURE);
        FxToolkit.run(() -> {
            view.packetLimitControl().setText("12");
            view.packetLimitControl().fireEvent(new ActionEvent());
        });
        assertTrue(FxToolkit.call(() -> view.packetLimitField().invalid()));
        assertEquals(UserSettings.DEFAULT_MAX_PACKETS, app.settings().current().maxPacketsPerCapture());
        FxToolkit.run(() -> {
            view.packetLimitControl().setText("200 000");
            view.packetLimitControl().fireEvent(new ActionEvent());
        });
        HomeTestSupport.waitFor(app, () -> app.settings().current().maxPacketsPerCapture() == 200_000);
    }

    @Test
    void wrongCurrentPasswordGoesUnderItsField() {
        AccountView view = open(Category.PASSWORD);
        FxToolkit.run(() -> {
            view.currentPasswordInput().control().setText("not-my-password");
            view.newPasswordInput().control().setText("granite-Harbour-41");
            view.confirmPasswordInput().control().setText("granite-Harbour-41");
            view.submitPasswordChange();
        });
        HomeTestSupport.waitFor(app, () -> view.currentPasswordInput().field().invalid());
        assertFalse(FxToolkit.call(() -> view.changePasswordButton().isDisabled()));
    }

    @Test
    void passwordChangesAndTheFieldsEmpty() throws Exception {
        AccountView view = open(Category.PASSWORD);
        FxToolkit.run(() -> {
            view.currentPasswordInput().control().setText("terrascope-demo");
            view.newPasswordInput().control().setText("granite-Harbour-41");
            view.confirmPasswordInput().control().setText("granite-Harbour-41");
            view.submitPasswordChange();
        });
        HomeTestSupport.waitFor(app, () -> view.savedNote(Category.PASSWORD).showing());
        assertTrue(FxToolkit.call(() -> view.newPasswordInput().isEmpty()));
        app.accounts().signOut();
        assertNotNull(app.accounts().signIn("alex", "granite-Harbour-41".toCharArray()));
    }

    @Test
    void deleteMyDataNeedsTheWordAndThePassword() {
        AccountView view = open(Category.YOUR_DATA);
        HomeTestSupport.waitFor(app, () -> view.counts() != null);
        assertTrue(FxToolkit.call(() -> view.counts().scans()) > 0);
        FxToolkit.run(() -> view.deleteDataButton().fire());
        HomeTestSupport.waitFor(app, () -> view.deleteDialog() != null);
        DeleteDialog dialog = FxToolkit.call(view::deleteDialog);
        assertTrue(FxToolkit.call(() -> dialog.confirmButton().isDisabled()));
        FxToolkit.run(() -> dialog.wordControl().setText("DELETE"));
        assertTrue(FxToolkit.call(() -> dialog.confirmButton().isDisabled()));
        FxToolkit.run(() -> {
            dialog.passwordInput().control().setText("wrong-password");
            dialog.confirmButton().fire();
        });
        HomeTestSupport.waitFor(app, () -> dialog.passwordInput().field().invalid());
        assertTrue(FxToolkit.call(() -> dialog.dialog().showing()));
        FxToolkit.run(() -> {
            dialog.passwordInput().control().setText("terrascope-demo");
            dialog.confirmButton().fire();
        });
        HomeTestSupport.waitFor(app, () -> !dialog.dialog().showing());
        HomeTestSupport.waitFor(app, () -> view.counts().scans() == 0 && view.counts().devices() == 0);
        assertTrue(app.accounts().current().isPresent());
    }

    @Test
    void exportWritesAFileIntoTheChosenFolder() throws Exception {
        AccountView view = open(Category.YOUR_DATA);
        Path folder = Files.createDirectories(home.resolve("exports"));
        FxToolkit.run(() -> view.exportTo(folder));
        HomeTestSupport.waitFor(app, () -> {
            try (var files = Files.list(folder)) {
                return files.anyMatch(p -> p.getFileName().toString().endsWith(".json"));
            } catch (java.io.IOException e) {
                return false;
            }
        });
    }

    @Test
    void hidingClearsThePasswordFields() {
        AccountView view = open(Category.PASSWORD);
        FxToolkit.run(() -> {
            view.currentPasswordInput().control().setText("terrascope-demo");
            view.onHidden();
        });
        assertTrue(FxToolkit.call(() -> view.currentPasswordInput().isEmpty()));
    }
}
