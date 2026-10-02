package com.terrascope;

import com.terrascope.core.AppContext;
import com.terrascope.core.Events.SignedIn;
import com.terrascope.core.Events.SignedOut;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.core.Threads;
import com.terrascope.ui.auth.SignInView;
import com.terrascope.ui.kit.BrandMark;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.EmptyState;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.LoadingIndicator;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.Theme;
import com.terrascope.ui.shell.MainShell;
import com.terrascope.ui.shell.ViewIds;
import javafx.animation.PauseTransition;
import javafx.application.Application;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.input.Clipboard;
import javafx.scene.input.ClipboardContent;
import javafx.scene.layout.StackPane;
import javafx.stage.Stage;
import javafx.util.Duration;

import java.lang.System.Logger.Level;
import java.time.Clock;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.function.Supplier;

/**
 * The application: one window that shows the sign-in screen while nobody is signed in and the
 * {@link MainShell} after {@code SignedIn} (320 ms cross-fade), and returns to sign-in on
 * {@code SignedOut}. The context is built off the JavaFX thread with {@link Wiring#fromSystem()};
 * when that fails (an engine module not built yet, a database that cannot be opened) the window
 * says so in words and offers sample data instead of dying.
 *
 * <p>{@link #stop()} disposes the screens and terminals and closes the context, so that the JVM
 * ends by itself.
 */
public final class App extends Application {

    public static final String TITLE = "TerraScope";
    public static final double DEFAULT_WIDTH = 1440;
    public static final double DEFAULT_HEIGHT = 900;
    public static final double MIN_WIDTH = 1100;
    public static final double MIN_HEIGHT = 700;

    private static final System.Logger LOG = System.getLogger(App.class.getName());

    private final StackPane root = new StackPane();
    private final List<Subscription> subscriptions = new ArrayList<>();
    private Stage stage;
    private AppContext context;
    private SignInView signIn;
    private MainShell shell;
    private boolean stopping;

    @Override
    public void start(Stage stage) {
        this.stage = stage;
        stage.setTitle(TITLE);
        try {
            stage.getIcons().setAll(BrandMark.windowIcons());
        } catch (RuntimeException e) {
            LOG.log(Level.WARNING, "Window icons could not be drawn", e);
        }
        root.getStyleClass().add("ts-startup");
        root.getChildren().setAll(new LoadingIndicator("Starting TerraScope"));
        Scene scene = new Scene(root, DEFAULT_WIDTH, DEFAULT_HEIGHT);
        Theme.apply(scene);
        stage.setScene(scene);
        stage.setMinWidth(MIN_WIDTH);
        stage.setMinHeight(MIN_HEIGHT);
        stage.show();
        scheduleExitIfAsked();
        build(App::wiringFromSystem);
    }

    private static AppContext wiringFromSystem() {
        if (Boolean.getBoolean("terrascope.demo") && Boolean.getBoolean("terrascope.demo.signedIn")) {
            return Wiring.demoSignedIn();
        }
        return Wiring.fromSystem();
    }

    private void build(Supplier<AppContext> wiring) {
        root.getChildren().setAll(new LoadingIndicator("Starting TerraScope"));
        CompletableFuture.supplyAsync(wiring, Threads.io()).whenComplete((built, failure) -> Fx.run(() -> {
            if (stopping) {
                if (built != null) {
                    built.close();
                }
                return;
            }
            if (failure != null) {
                startupFailed(Problem.unwrap(failure));
            } else {
                contextReady(built);
            }
        }));
    }

    private void contextReady(AppContext built) {
        context = built;
        if (built.demo()) {
            stage.setTitle(TITLE + " — sample data");
        }
        subscriptions.add(built.events().subscribe(SignedIn.class, Fx.on(e -> showShell())));
        subscriptions.add(built.events().subscribe(SignedOut.class, Fx.on(e -> showSignIn())));
        if (built.accounts().current().isPresent()) {
            showShell();
        } else {
            showSignIn();
        }
    }

    private void showSignIn() {
        if (stopping || context == null || (signIn != null && shell == null)) {
            return;
        }
        disposeShell();
        try {
            signIn = new SignInView(context);
            swap(signIn.node());
            signIn.onShown();
        } catch (RuntimeException | LinkageError e) {
            LOG.log(Level.ERROR, "The sign-in screen failed", e);
            signIn = null;
            Problem cause = Problem.of(e);
            swap(EmptyState.error(new Problem("The sign-in screen could not be opened.", Problem.UNEXPECTED_ADVICE,
                    cause.unexpected() ? cause.detail() : cause.message()), this::showSignIn));
        }
    }

    private void showShell() {
        if (stopping || context == null || shell != null || context.accounts().current().isEmpty()) {
            return;
        }
        disposeSignIn();
        shell = new MainShell(context, Clock.systemDefaultZone());
        swap(shell.node());
        shell.start(ViewIds.DASHBOARD);
    }

    private void swap(Node next) {
        List<Node> old = List.copyOf(root.getChildren());
        root.getChildren().add(next);
        next.setOpacity(0);
        Motion.fadeIn(next, Motion.Tier.LARGE);
        if (next.getOpacity() >= 1) {
            root.getChildren().removeAll(old);
        } else {
            PauseTransition later = new PauseTransition(Motion.enter(Motion.Tier.LARGE).add(Duration.millis(20)));
            later.setOnFinished(e -> root.getChildren().removeAll(old));
            later.play();
        }
    }

    private void startupFailed(Throwable failure) {
        LOG.log(Level.ERROR, "TerraScope could not start", failure);
        root.getChildren().setAll(startupProblem(failure, () -> build(Wiring::demo), stage::close));
    }

    /**
     * The window content shown when the context cannot be built: what failed in words, the
     * technical detail, "Use sample data", "Copy details" and "Close". Public for the snapshot
     * harness. JavaFX thread.
     */
    public static Node startupProblem(Throwable failure, Runnable useSampleData, Runnable close) {
        boolean notBuilt = failure instanceof UnsupportedOperationException;
        String body = notBuilt
                ? "Part of TerraScope is not built yet: " + sentence(failure.getMessage())
                + " You can look around with sample data in the meantime."
                : "Something TerraScope needs did not open: " + sentence(failure.getMessage())
                + " Close TerraScope and try again, or look around with sample data.";
        EmptyState problem = new EmptyState(Icon.ALERT_CIRCLE, "TerraScope could not start", body);
        problem.setDetail(Problem.describe(failure));
        problem.markAsProblem();
        problem.setPrimaryAction("Use sample data", useSampleData);
        Button copy = Buttons.ghost("Copy details");
        copy.setOnAction(e -> {
            ClipboardContent content = new ClipboardContent();
            content.putString(Problem.describe(failure));
            Clipboard.getSystemClipboard().setContent(content);
        });
        Button closeButton = Buttons.secondary("Close");
        closeButton.setOnAction(e -> close.run());
        problem.addButton(copy);
        problem.addButton(closeButton);
        problem.getStyleClass().add("ts-startup");
        return problem;
    }

    private static String sentence(String text) {
        if (text == null || text.isBlank()) {
            return "no reason was given.";
        }
        String trimmed = text.strip();
        String first = trimmed.substring(0, 1).toLowerCase(java.util.Locale.ROOT) + trimmed.substring(1);
        return first.endsWith(".") ? first : first + ".";
    }

    private void scheduleExitIfAsked() {
        String value = System.getProperty("terrascope.exitAfter", "");
        if (value.isBlank()) {
            return;
        }
        try {
            double seconds = Double.parseDouble(value);
            PauseTransition wait = new PauseTransition(Duration.seconds(seconds));
            wait.setOnFinished(e -> {
                LOG.log(Level.INFO, "terrascope.exitAfter reached, closing the window");
                stage.close();
            });
            wait.play();
        } catch (NumberFormatException e) {
            LOG.log(Level.WARNING, "terrascope.exitAfter is not a number: " + value);
        }
    }

    private void disposeShell() {
        if (shell != null) {
            shell.dispose();
            shell = null;
            if (context != null) {
                try {
                    context.terminals().closeAll();
                } catch (RuntimeException e) {
                    LOG.log(Level.WARNING, "Closing terminals failed", e);
                }
            }
        }
    }

    private void disposeSignIn() {
        if (signIn != null) {
            try {
                signIn.onHidden();
                signIn.dispose();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Closing the sign-in screen failed", e);
            }
            signIn = null;
        }
    }

    @Override
    public void stop() {
        stopping = true;
        disposeShell();
        disposeSignIn();
        subscriptions.forEach(Subscription::close);
        subscriptions.clear();
        if (context != null) {
            try {
                context.terminals().closeAll();
            } catch (RuntimeException e) {
                LOG.log(Level.WARNING, "Closing terminals failed", e);
            }
            context.close();
            context = null;
        }
    }
}
