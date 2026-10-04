package com.terrascope.ui.auth;

import com.terrascope.core.AppContext;
import com.terrascope.fx3d.HeroScene;
import com.terrascope.model.account.Session;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;
import com.terrascope.service.TerraScopeException;
import com.terrascope.ui.kit.Banner;
import com.terrascope.ui.kit.BrandMark;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.FormField;
import com.terrascope.ui.kit.Formats;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Problem;
import com.terrascope.ui.kit.Tone;
import com.terrascope.ui.kit.UiWork;
import com.terrascope.ui.shell.Toasts;
import javafx.animation.KeyFrame;
import javafx.animation.Timeline;
import javafx.application.Platform;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Hyperlink;
import javafx.scene.control.Label;
import javafx.scene.control.TextField;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.layout.VBox;
import javafx.util.Duration;

import java.time.Clock;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;
import java.util.Objects;

/**
 * Sign in and create account. Shown by the app while nobody is signed in; it is not a
 * {@code View} because the shell does not exist yet. Success is announced only by the
 * {@code SignedIn} event, which makes the app switch to the shell. Created and used on the
 * JavaFX thread.
 *
 * <p>The hero globe fills the window; the card (360 wide, 96 from the right edge, vertically
 * centred) holds either the sign-in form or the create-account form, swapped in place. Every
 * blocking account call runs off the JavaFX thread; the password fields are cleared when the
 * screen is hidden.
 */
public final class SignInView {

    /** Which form the card shows. */
    enum Mode { SIGN_IN, CREATE }

    /** Where the words of a failed account call belong. */
    enum Target { USERNAME, PASSWORD, LOCK, FORM }

    static final double CARD_WIDTH = 360;
    static final double CARD_RIGHT = 96;

    private static final String STYLESHEET = Objects.requireNonNull(
            SignInView.class.getResource("auth.css"), "auth.css").toExternalForm();

    private final AppContext app;
    private final AccountService accounts;
    private final Clock clock;
    private final StackPane root = new StackPane();
    private final HeroScene hero;
    private final UiWork.Scope work;

    private final Label heading = new Label();
    private final TextField username = new TextField();
    private final FormField usernameField = new FormField("User name", username);
    private final TextField displayName = new TextField();
    private final FormField displayNameField = new FormField("Display name (optional)", displayName);
    private final PasswordInput password = new PasswordInput("Password", true);
    private final PasswordInput confirm = new PasswordInput("Confirm password", true);
    private final StrengthMeter meter = new StrengthMeter();
    private final Banner banner = new Banner(Tone.DANGER, "");
    private final Button submit = Buttons.large(Buttons.primary("Sign in"));
    private final Label switchQuestion = new Label();
    private final Hyperlink switchLink = new Hyperlink();
    private final VBox form = new VBox();

    private Mode mode = Mode.SIGN_IN;
    private boolean busy;
    private boolean userTouched;
    private Instant lockedUntil;
    private Timeline countdown;
    private boolean disposed;

    public SignInView(AppContext app) {
        this(app, Clock.systemUTC());
    }

    SignInView(AppContext app, Clock clock) {
        this.app = Objects.requireNonNull(app);
        this.accounts = app.accounts();
        this.clock = Objects.requireNonNull(clock);
        this.work = new UiWork.Scope(new InlineToasts());
        this.hero = new HeroScene();
        hero.setReducedMotion(app.settings().current().reducedMotion());

        root.getStyleClass().addAll("ts-startup", "ts-signin");
        root.getStylesheets().add(STYLESHEET);
        root.setMinSize(0, 0);

        // The hero fills the window and frames the globe in the space left of the card itself.
        Node heroNode = hero.node();
        VBox card = buildCard();
        StackPane.setAlignment(card, Pos.CENTER_RIGHT);
        StackPane.setMargin(card, new javafx.geometry.Insets(24, CARD_RIGHT, 24, 24));
        root.getChildren().addAll(heroNode, card);

        username.textProperty().addListener((obs, was, now) -> {
            userTouched = true;
            usernameField.clearState();
        });
        displayName.textProperty().addListener((obs, was, now) -> displayNameField.clearState());
        password.control().textProperty().addListener((obs, was, now) -> {
            userTouched = true;
            password.field().clearState();
            updateMeter();
        });
        confirm.control().textProperty().addListener((obs, was, now) -> confirm.field().clearState());
        submit.setDefaultButton(true);
        submit.setOnAction(e -> submit());
        switchLink.setOnAction(e -> setMode(mode == Mode.SIGN_IN ? Mode.CREATE : Mode.SIGN_IN));
        applyMode();
        work.run(accounts::hasAnyAccount, any -> {
            if (!any && !userTouched && mode == Mode.SIGN_IN) {
                setMode(Mode.CREATE);
            }
        }, problem -> showProblem(problem.message(), problem.advice()));
    }

    /** Fills the window; always the same node. */
    public Node node() {
        return root;
    }

    /** The screen became visible: start the hero, focus the first field. */
    public void onShown() {
        if (disposed) {
            return;
        }
        hero.setReducedMotion(app.settings().current().reducedMotion());
        hero.play();
        Platform.runLater(() -> {
            if (!disposed) {
                firstEmptyField().requestFocus();
            }
        });
    }

    /** The screen was hidden: pause the hero, clear the password fields. */
    public void onHidden() {
        if (disposed) {
            return;
        }
        hero.pause();
        password.clear();
        confirm.clear();
    }

    public void dispose() {
        if (disposed) {
            return;
        }
        disposed = true;
        work.close();
        stopCountdown();
        password.clear();
        confirm.clear();
        hero.dispose();
    }

    // Layout -----------------------------------------------------------------------------------

    private VBox buildCard() {
        Label brandName = new Label("TerraScope");
        brandName.getStyleClass().add("ts-section");
        HBox brand = new HBox(8, BrandMark.node(24), brandName);
        brand.setAlignment(Pos.CENTER_LEFT);

        heading.getStyleClass().add("ts-display");

        username.getStyleClass().add("ts-large");
        displayName.getStyleClass().add("ts-large");
        submit.setMaxWidth(Double.MAX_VALUE);

        banner.setManaged(false);
        banner.setVisible(false);

        switchQuestion.getStyleClass().add("ts-caption");
        HBox switchRow = new HBox(2, switchQuestion, switchLink);
        switchRow.setAlignment(Pos.CENTER_LEFT);

        Label lock = new Label("Your account stays on this computer.", Icons.of(Icon.LOCK));
        lock.getStyleClass().addAll("ts-caption", "ts-signin-lock");
        lock.setWrapText(true);
        lock.setMinHeight(Region.USE_PREF_SIZE);

        form.getStyleClass().add("ts-form");
        meter.getStyleClass().add("ts-signin-meter");

        VBox card = new VBox(brand, heading, form, banner, submit, switchRow, lock);
        card.getStyleClass().addAll("ts-card", "ts-signin-card");
        card.setMinWidth(CARD_WIDTH);
        card.setPrefWidth(CARD_WIDTH);
        card.setMaxWidth(CARD_WIDTH);
        card.setMaxHeight(Region.USE_PREF_SIZE);
        return card;
    }

    void setMode(Mode next) {
        if (next == mode || busy) {
            return;
        }
        mode = next;
        applyMode();
        firstEmptyField().requestFocus();
    }

    private void applyMode() {
        clearErrors();
        password.clear();
        confirm.clear();
        if (mode == Mode.SIGN_IN) {
            heading.setText("Sign in");
            form.getChildren().setAll(usernameField, password.field());
            switchQuestion.setText("New here?");
            switchLink.setText("Create account");
        } else {
            heading.setText("Create account");
            form.getChildren().setAll(usernameField, displayNameField, password.field(), meter, confirm.field());
            switchQuestion.setText("Already have an account?");
            switchLink.setText("Sign in");
        }
        updateMeter();
        refreshButton();
    }

    private TextField firstEmptyField() {
        if (username.getText().isBlank()) {
            return username;
        }
        return password.activeControl();
    }

    private void updateMeter() {
        if (mode != Mode.CREATE) {
            return;
        }
        char[] candidate = password.read();
        try {
            meter.update(accounts, candidate);
        } finally {
            Arrays.fill(candidate, '\0');
        }
    }

    // Submit -----------------------------------------------------------------------------------

    void submit() {
        if (busy || submit.isDisabled()) {
            return;
        }
        clearErrors();
        String name = username.getText().strip();
        boolean ok = true;
        if (name.isEmpty()) {
            usernameField.showError("Enter your user name.");
            ok = false;
        }
        if (password.isEmpty()) {
            password.field().showError(mode == Mode.SIGN_IN ? "Enter your password." : "Choose a password.");
            ok = false;
        }
        if (mode == Mode.CREATE && ok) {
            char[] candidate = password.read();
            char[] again = confirm.read();
            try {
                List<String> problems = accounts.passwordProblems(candidate);
                if (!problems.isEmpty()) {
                    password.field().showError(problems.getFirst());
                    ok = false;
                } else if (!PasswordInput.same(candidate, again)) {
                    confirm.field().showError("The passwords do not match. Type the same password twice.");
                    ok = false;
                }
            } finally {
                Arrays.fill(candidate, '\0');
                Arrays.fill(again, '\0');
            }
        }
        if (!ok) {
            focusFirstError();
            return;
        }
        if (mode == Mode.SIGN_IN) {
            signIn(name);
        } else {
            register(name, displayName.getText().strip());
        }
    }

    private void signIn(String name) {
        char[] secret = password.read();
        setBusy(true, "Signing in");
        work.run(() -> Outcome.of(() -> accounts.signIn(name, secret)), this::finished, this::failed);
    }

    private void register(String name, String shownName) {
        char[] secret = password.read();
        char[] forSignIn = secret.clone();
        setBusy(true, "Creating account");
        work.run(() -> {
            try {
                return Outcome.of(() -> {
                    accounts.register(name, shownName, secret);
                    return accounts.signIn(name, forSignIn);
                });
            } finally {
                Arrays.fill(secret, '\0');
                Arrays.fill(forSignIn, '\0');
            }
        }, this::finished, this::failed);
    }

    private void finished(Outcome outcome) {
        if (outcome.failure() == null) {
            // The SignedIn event switches the window to the shell; nothing else to do here.
            password.clear();
            confirm.clear();
            return;
        }
        setBusy(false, null);
        AccountException failure = outcome.failure();
        switch (target(failure.kind(), mode)) {
            case USERNAME -> usernameField.showError(words(failure));
            case PASSWORD -> {
                if (mode == Mode.SIGN_IN) {
                    password.clear();
                }
                password.field().showError(words(failure));
            }
            case LOCK -> {
                password.clear();
                showProblem(failure.getMessage(), failure.advice(), Tone.WARNING);
                startLockout(failure.retryAfter());
            }
            case FORM -> showProblem(failure.getMessage(), failure.advice());
        }
        focusFirstError();
    }

    private void failed(Problem problem) {
        setBusy(false, null);
        showProblem(problem.message(), problem.advice());
    }

    /** Where the words of a failure go, in a given form. */
    static Target target(AccountException.Kind kind, Mode mode) {
        return switch (kind) {
            case INVALID_USERNAME, USERNAME_TAKEN -> Target.USERNAME;
            case WEAK_PASSWORD -> Target.PASSWORD;
            case WRONG_CREDENTIALS -> mode == Mode.SIGN_IN ? Target.PASSWORD : Target.FORM;
            case LOCKED_OUT -> Target.LOCK;
            case NOT_SIGNED_IN, STORAGE -> Target.FORM;
        };
    }

    /** The message, then the advice. */
    static String words(TerraScopeException failure) {
        String advice = failure.advice();
        return advice.isBlank() ? failure.getMessage() : failure.getMessage() + " " + advice;
    }

    // Lockout ----------------------------------------------------------------------------------

    private void startLockout(java.time.Duration retryAfter) {
        if (retryAfter == null || retryAfter.isNegative() || retryAfter.isZero()) {
            return;
        }
        lockedUntil = clock.instant().plus(retryAfter);
        stopCountdown();
        countdown = new Timeline(new KeyFrame(Duration.millis(250), e -> refreshButton()));
        countdown.setCycleCount(Timeline.INDEFINITE);
        countdown.play();
        refreshButton();
    }

    private void stopCountdown() {
        if (countdown != null) {
            countdown.stop();
            countdown = null;
        }
    }

    /** "Try again in 4 min 12 s"; whole seconds, rounded up. */
    static String lockLabel(java.time.Duration remaining) {
        long seconds = Math.max(1, (remaining.toMillis() + 999) / 1000);
        return "Try again in " + Formats.duration(java.time.Duration.ofSeconds(seconds));
    }

    void refreshButton() {
        if (busy) {
            return;
        }
        String idle = mode == Mode.SIGN_IN ? "Sign in" : "Create account";
        if (mode == Mode.SIGN_IN && lockedUntil != null) {
            java.time.Duration remaining = java.time.Duration.between(clock.instant(), lockedUntil);
            if (remaining.isNegative() || remaining.isZero()) {
                lockedUntil = null;
                stopCountdown();
                hideProblem();
            } else {
                submit.setText(lockLabel(remaining));
                submit.setDisable(true);
                return;
            }
        }
        submit.setText(idle);
        submit.setDisable(false);
    }

    // State helpers ----------------------------------------------------------------------------

    private void setBusy(boolean value, String words) {
        busy = value;
        username.setDisable(value);
        displayName.setDisable(value);
        password.setDisable(value);
        confirm.setDisable(value);
        switchLink.setDisable(value);
        if (value) {
            submit.setText(words + "…");
            submit.setDisable(true);
        } else {
            refreshButton();
        }
    }

    private void clearErrors() {
        usernameField.clearState();
        displayNameField.clearState();
        password.field().clearState();
        confirm.field().clearState();
        if (lockedUntil == null) {
            hideProblem();
        }
    }

    private void focusFirstError() {
        if (usernameField.invalid()) {
            username.requestFocus();
        } else if (password.field().invalid()) {
            password.requestFocus();
        } else if (confirm.field().invalid()) {
            confirm.requestFocus();
        }
    }

    private void showProblem(String message, String advice) {
        showProblem(message, advice, Tone.DANGER);
    }

    private void showProblem(String message, String advice, Tone tone) {
        banner.setTone(tone);
        banner.setText(advice == null || advice.isBlank() ? message : message + " " + advice);
        banner.setManaged(true);
        banner.setVisible(true);
    }

    private void hideProblem() {
        banner.setManaged(false);
        banner.setVisible(false);
    }

    // For tests --------------------------------------------------------------------------------

    Mode mode() {
        return mode;
    }

    TextField usernameControl() {
        return username;
    }

    TextField displayNameControl() {
        return displayName;
    }

    PasswordInput passwordInput() {
        return password;
    }

    PasswordInput confirmInput() {
        return confirm;
    }

    Button submitButton() {
        return submit;
    }

    StrengthMeter meter() {
        return meter;
    }

    Banner banner() {
        return banner;
    }

    FormField usernameField() {
        return usernameField;
    }

    boolean busy() {
        return busy;
    }

    // Internals --------------------------------------------------------------------------------

    /** The result of a sign-in or register call: a session, or the account failure in words. */
    record Outcome(Session session, AccountException failure) {

        interface Call {
            Session call() throws AccountException;
        }

        static Outcome of(Call call) {
            try {
                return new Outcome(call.call(), null);
            } catch (AccountException failure) {
                return new Outcome(null, failure);
            }
        }
    }

    /** There is no shell yet: failures of background work show in the card's banner. */
    private final class InlineToasts implements Toasts {
        @Override
        public void info(String message) {
        }

        @Override
        public void success(String message) {
        }

        @Override
        public void warning(String message) {
            com.terrascope.core.Fx.run(() -> showProblem(message, "", Tone.WARNING));
        }

        @Override
        public void error(String message, String advice) {
            com.terrascope.core.Fx.run(() -> showProblem(message, advice));
        }
    }
}
