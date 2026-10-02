package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.demo.SampleServices;
import com.terrascope.demo.SampleTime;
import com.terrascope.dev.FxToolkit;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.Screen;
import javafx.scene.Scene;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Shared helpers for the tests of the sign-in, dashboard and account screens. */
public final class HomeTestSupport {

    private HomeTestSupport() {
    }

    /** Sample services on a manual clock; the sample user "alex" signed in when asked. */
    public static AppContext sample(Path home, boolean signedIn) {
        SampleServices services = SampleServices.create(SampleTime.manual(SampleTime.REFERENCE), new EventBus());
        if (signedIn) {
            services.signInSampleUser();
        }
        return services.context(new AppPaths(home));
    }

    /** The same context whose accounts say that none exists yet. */
    public static AppContext freshInstall(AppContext app) {
        return FreshInstall.of(app);
    }

    /** A new account, signed in; acknowledged or not. Off the JavaFX thread. */
    public static void signInNewUser(AppContext app, String name, boolean acknowledged) throws Exception {
        app.accounts().register(name, "", "granite-Harbour-41".toCharArray());
        app.accounts().signIn(name, "granite-Harbour-41".toCharArray());
        if (acknowledged) {
            app.accounts().acknowledgeAuthorizedUse();
        }
        app.events().drain(Duration.ofSeconds(5));
    }

    /** A shell in a window-less scene, started on {@code first}. */
    public static MainShell shell(AppContext app, List<Screen> screens, String first) {
        return FxToolkit.call(() -> {
            MainShell shell = new MainShell(app, Clock.systemDefaultZone(), screens);
            new Scene(shell.node(), 1440, 900);
            shell.start(first);
            return shell;
        });
    }

    /** Waits until {@code condition}, checked on the JavaFX thread, holds; fails after ten seconds. */
    public static void waitFor(AppContext app, BooleanSupplier condition) {
        long end = System.nanoTime() + Duration.ofSeconds(10).toNanos();
        while (!FxToolkit.call(condition::getAsBoolean)) {
            if (System.nanoTime() > end) {
                throw new AssertionError("Condition not reached within 10 s");
            }
            app.events().drain(Duration.ofSeconds(1));
            try {
                Thread.sleep(20);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                throw new AssertionError(e);
            }
        }
    }

    /** Lets queued events and JavaFX work run. */
    public static void settle(AppContext app) {
        for (int i = 0; i < 3; i++) {
            app.events().drain(Duration.ofSeconds(5));
            FxToolkit.call(() -> null);
        }
    }
}
