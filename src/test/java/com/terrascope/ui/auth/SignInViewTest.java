package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.dev.FxToolkit;
import com.terrascope.model.account.PasswordStrength;
import com.terrascope.service.AccountException.Kind;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Motion;
import javafx.scene.Scene;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.nio.file.Path;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class SignInViewTest {

    @TempDir
    Path home;

    private AppContext app;
    private SignInView view;

    @BeforeAll
    static void toolkit() {
        FxToolkit.start();
        Motion.setAnimationsEnabled(false);
    }

    @AfterEach
    void tearDown() {
        if (view != null) {
            FxToolkit.run(view::dispose);
        }
        if (app != null) {
            app.close();
        }
    }

    private void open(AppContext context) {
        view = FxToolkit.call(() -> {
            SignInView created = new SignInView(context);
            new Scene(new javafx.scene.layout.StackPane(created.node()), 1440, 900);
            created.onShown();
            return created;
        });
    }

    @Test
    void failuresGoUnderTheRightField() {
        assertEquals(SignInView.Target.USERNAME, SignInView.target(Kind.USERNAME_TAKEN, SignInView.Mode.CREATE));
        assertEquals(SignInView.Target.USERNAME, SignInView.target(Kind.INVALID_USERNAME, SignInView.Mode.CREATE));
        assertEquals(SignInView.Target.PASSWORD, SignInView.target(Kind.WEAK_PASSWORD, SignInView.Mode.CREATE));
        assertEquals(SignInView.Target.PASSWORD, SignInView.target(Kind.WRONG_CREDENTIALS, SignInView.Mode.SIGN_IN));
        assertEquals(SignInView.Target.LOCK, SignInView.target(Kind.LOCKED_OUT, SignInView.Mode.SIGN_IN));
        assertEquals(SignInView.Target.FORM, SignInView.target(Kind.STORAGE, SignInView.Mode.SIGN_IN));
    }

    @Test
    void lockLabelCountsWholeSecondsUp() {
        String t = Formats.THIN;
        assertEquals("Try again in 4" + t + "min 12" + t + "s", SignInView.lockLabel(Duration.ofSeconds(252)));
        assertEquals("Try again in 30" + t + "s", SignInView.lockLabel(Duration.ofMillis(29_200)));
        assertEquals("Try again in 1" + t + "s", SignInView.lockLabel(Duration.ofMillis(10)));
    }

    @Test
    void meterFillsOneSegmentPerStep() {
        assertEquals(0, StrengthMeter.filledSegments(null));
        assertEquals(1, StrengthMeter.filledSegments(PasswordStrength.TOO_SHORT));
        assertEquals(2, StrengthMeter.filledSegments(PasswordStrength.WEAK));
        assertEquals(3, StrengthMeter.filledSegments(PasswordStrength.FAIR));
        assertEquals(4, StrengthMeter.filledSegments(PasswordStrength.STRONG));
    }

    @Test
    void freshInstallOpensOnCreateAccount() {
        app = HomeTestSupport.sample(home, false);
        open(HomeTestSupport.freshInstall(app));
        HomeTestSupport.waitFor(app, () -> view.mode() == SignInView.Mode.CREATE);
        assertEquals("Create account", FxToolkit.call(() -> view.submitButton().getText()));
    }

    @Test
    void emptyPasswordFieldsAreDrawnLikeTheOtherInputs() {
        app = HomeTestSupport.sample(home, false);
        open(HomeTestSupport.freshInstall(app));
        HomeTestSupport.waitFor(app, () -> view.mode() == SignInView.Mode.CREATE);
        FxToolkit.run(() -> {
            javafx.scene.Scene scene = view.node().getScene();
            com.terrascope.ui.kit.Theme.apply(scene);
            scene.getRoot().applyCss();
            scene.getRoot().layout();
            var username = view.usernameControl();
            for (var input : List.of(view.passwordInput(), view.confirmInput())) {
                var field = input.control();
                assertTrue(field.getText().isEmpty());
                assertTrue(field.isVisible() && field.getWidth() >= username.getWidth() - 1,
                        "empty password field is shown at full width: " + field.getWidth());
                assertEquals(username.getHeight(), field.getHeight(), 0.5);
                assertEquals(username.getBackground().getFills(), field.getBackground().getFills(),
                        "same border and fill as the user name field");
            }
        });
    }

    @Test
    void existingAccountsStayOnSignIn() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        HomeTestSupport.settle(app);
        assertEquals(SignInView.Mode.SIGN_IN, FxToolkit.call(view::mode));
    }

    @Test
    void wrongPasswordShowsUnderThePasswordAndClearsIt() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        FxToolkit.run(() -> {
            view.usernameControl().setText("alex");
            view.passwordInput().control().setText("not-it");
            view.submit();
        });
        HomeTestSupport.waitFor(app, () -> view.passwordInput().field().invalid());
        assertTrue(FxToolkit.call(() -> view.passwordInput().isEmpty()));
        assertFalse(FxToolkit.call(view::busy));
        assertTrue(app.accounts().current().isEmpty());
    }

    @Test
    void emptyFieldsAreCaughtBeforeAnyCall() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        FxToolkit.run(view::submit);
        assertTrue(FxToolkit.call(() -> view.usernameField().invalid()));
        assertTrue(FxToolkit.call(() -> view.passwordInput().field().invalid()));
        assertFalse(FxToolkit.call(view::busy));
    }

    @Test
    void lockoutDisablesTheButtonWithACountdown() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        for (int i = 0; i < 5; i++) {
            String wrong = "wrong-" + i;
            FxToolkit.run(() -> {
                view.usernameControl().setText("alex");
                view.passwordInput().control().setText(wrong);
                view.submit();
            });
            HomeTestSupport.waitFor(app, () -> !view.busy());
        }
        assertTrue(FxToolkit.call(() -> view.submitButton().isDisabled()));
        assertTrue(FxToolkit.call(() -> view.submitButton().getText().startsWith("Try again in ")));
        assertTrue(FxToolkit.call(() -> view.banner().isVisible()));
    }

    @Test
    void createAccountRegistersThenSignsInThroughTheEvent() {
        app = HomeTestSupport.sample(home, false);
        List<SignedIn> signedIn = Collections.synchronizedList(new ArrayList<>());
        app.events().subscribe(SignedIn.class, signedIn::add);
        open(app);
        FxToolkit.run(() -> {
            view.setMode(SignInView.Mode.CREATE);
            view.usernameControl().setText("sam");
            view.displayNameControl().setText("Sam Okafor");
            view.passwordInput().control().setText("granite-Harbour-41");
            view.confirmInput().control().setText("granite-Harbour-41");
        });
        assertEquals(PasswordStrength.STRONG, FxToolkit.call(() -> view.meter().strength()));
        FxToolkit.run(view::submit);
        HomeTestSupport.waitFor(app, () -> !signedIn.isEmpty());
        assertEquals("sam", signedIn.getFirst().session().user().username());
        assertEquals("Sam Okafor", app.accounts().current().orElseThrow().user().displayName());
    }

    @Test
    void mismatchedConfirmationIsCaughtUnderTheConfirmField() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        FxToolkit.run(() -> {
            view.setMode(SignInView.Mode.CREATE);
            view.usernameControl().setText("sam");
            view.passwordInput().control().setText("granite-Harbour-41");
            view.confirmInput().control().setText("granite-Harbour-14");
            view.submit();
        });
        assertTrue(FxToolkit.call(() -> view.confirmInput().field().invalid()));
        assertFalse(FxToolkit.call(view::busy));
    }

    @Test
    void takenUserNameGoesUnderTheUserName() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        FxToolkit.run(() -> {
            view.setMode(SignInView.Mode.CREATE);
            view.usernameControl().setText("alex");
            view.passwordInput().control().setText("granite-Harbour-41");
            view.confirmInput().control().setText("granite-Harbour-41");
            view.submit();
        });
        HomeTestSupport.waitFor(app, () -> view.usernameField().invalid());
        assertTrue(app.accounts().current().isEmpty());
    }

    @Test
    void hidingClearsThePasswordFields() {
        app = HomeTestSupport.sample(home, false);
        open(app);
        FxToolkit.run(() -> {
            view.setMode(SignInView.Mode.CREATE);
            view.passwordInput().control().setText("secret-secret");
            view.confirmInput().control().setText("secret-secret");
            view.onHidden();
        });
        assertTrue(FxToolkit.call(() -> view.passwordInput().isEmpty()));
        assertTrue(FxToolkit.call(() -> view.confirmInput().isEmpty()));
    }

    @Test
    void passwordInputReadsACopyOfTheCharacters() {
        PasswordInput input = FxToolkit.call(() -> new PasswordInput("Password", false));
        char[] read = FxToolkit.call(() -> {
            input.control().setText("abc");
            return input.read();
        });
        assertEquals("abc", new String(read));
        read[0] = 'x';
        assertEquals("abc", FxToolkit.call(() -> input.control().getText()));
    }
}
