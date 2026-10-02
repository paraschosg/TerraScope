package com.terrascope.ui.kit;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.SettingsChanged;
import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.service.SettingsService;
import javafx.animation.Animation;
import javafx.animation.FadeTransition;
import javafx.animation.Interpolator;
import javafx.animation.ParallelTransition;
import javafx.animation.Transition;
import javafx.animation.TranslateTransition;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.scene.Node;
import javafx.util.Duration;

/**
 * The motion of DESIGN §H: four duration tiers, one enter and one exit curve, and the global
 * reduced-motion switch fed from {@code UserSettings.reducedMotion}.
 *
 * <p>Reduced motion: durations become 0 except opacity fades, which last at most 120 ms. Loops
 * (spinner, capturing disc) stop and show a static mark. Never animate hover, focus, rows,
 * numbers, selection or text.
 *
 * <p>All methods except the property accessors are for the JavaFX thread.
 */
public final class Motion {

    /** Duration tiers of §H. */
    public enum Tier {
        /** 150 ms: switch thumb, tooltip fade, inline "Saved". */ SMALL(150),
        /** 220 ms: drawers, sidebar collapse, toast enter, dialog. */ MEDIUM(220),
        /** 320 ms: sign-in to shell, camera moves. */ LARGE(320),
        /** 120 ms, linear: cross-fade of the content area. */ SCREEN(120);

        private final double millis;

        Tier(double millis) {
            this.millis = millis;
        }

        public double millis() {
            return millis;
        }
    }

    public static final Interpolator ENTER = Interpolator.SPLINE(0.2, 0, 0, 1);
    public static final Interpolator EXIT = Interpolator.SPLINE(0.4, 0, 1, 1);

    private static final double MAX_REDUCED_FADE = 120;
    private static final BooleanProperty REDUCED = new SimpleBooleanProperty(Motion.class, "reduced", false);
    private static volatile boolean enabled = true;

    private Motion() {
    }

    /** True when the user asked for reduced motion. Observe it to stop loops. */
    public static BooleanProperty reducedProperty() {
        return REDUCED;
    }

    public static boolean reduced() {
        return REDUCED.get() || !enabled;
    }

    public static void setReduced(boolean value) {
        Fx.run(() -> REDUCED.set(value));
    }

    /**
     * False makes every transition instant and stops loops; for snapshots and tests, where a
     * picture must not depend on timing. Not a user setting.
     */
    public static void setAnimationsEnabled(boolean value) {
        enabled = value;
    }

    public static boolean animationsEnabled() {
        return enabled;
    }

    /**
     * Follows the signed-in user's setting: applies it now and on every {@code SettingsChanged}.
     * Close the subscription when the session ends.
     */
    public static Subscription follow(SettingsService settings, EventBus events) {
        setReduced(settings.current().reducedMotion());
        return events.subscribe(SettingsChanged.class, changed -> setReduced(changed.settings().reducedMotion()));
    }

    /** Entry duration of a tier, honouring reduced motion (0). */
    public static Duration enter(Tier tier) {
        return reduced() ? Duration.ZERO : Duration.millis(tier.millis);
    }

    /** Exit duration: 0.75 x entry, honouring reduced motion. */
    public static Duration exit(Tier tier) {
        return reduced() ? Duration.ZERO : Duration.millis(tier.millis * 0.75);
    }

    /** Fade duration: like {@link #enter} but at most 120 ms instead of 0 with reduced motion. */
    public static Duration fade(Tier tier, boolean exiting) {
        if (!enabled) {
            return Duration.ZERO;
        }
        double millis = tier.millis * (exiting ? 0.75 : 1.0);
        return Duration.millis(REDUCED.get() ? Math.min(millis, MAX_REDUCED_FADE) : millis);
    }

    /** Fades {@code node} in from transparent. Returns the running animation (already finished when instant). */
    public static Animation fadeIn(Node node, Tier tier) {
        return play(fadeTransition(node, tier, false, 0, 1), () -> node.setOpacity(1));
    }

    /** Fades {@code node} out, then runs {@code after} (may be null). */
    public static Animation fadeOut(Node node, Tier tier, Runnable after) {
        return play(fadeTransition(node, tier, true, node.getOpacity(), 0), () -> {
            node.setOpacity(0);
            if (after != null) {
                after.run();
            }
        });
    }

    /** Fade in plus an 8 px rise (dialogs, toasts). The rise is dropped with reduced motion. */
    public static Animation riseIn(Node node, Tier tier) {
        FadeTransition fade = fadeTransition(node, tier, false, 0, 1);
        TranslateTransition rise = new TranslateTransition(enter(tier), node);
        rise.setFromY(8);
        rise.setToY(0);
        rise.setInterpolator(ENTER);
        return play(new ParallelTransition(fade, rise), () -> {
            node.setOpacity(1);
            node.setTranslateY(0);
        });
    }

    /** Runs {@code animation}; when its duration is zero applies {@code end} at once instead. */
    public static Animation play(Animation animation, Runnable end) {
        Duration total = animation.getTotalDuration();
        if (total.lessThanOrEqualTo(Duration.ZERO)) {
            end.run();
            return animation;
        }
        animation.setOnFinished(event -> end.run());
        animation.play();
        return animation;
    }

    /** A transition that calls {@code frame} with 0..1, eased; for sizes (drawer width, sidebar). */
    public static Animation tween(Tier tier, boolean exiting, java.util.function.DoubleConsumer frame) {
        Duration duration = exiting ? exit(tier) : enter(tier);
        Transition transition = new Transition() {
            {
                setCycleDuration(duration.lessThanOrEqualTo(Duration.ZERO) ? Duration.ONE : duration);
                setInterpolator(exiting ? EXIT : ENTER);
            }

            @Override
            protected void interpolate(double fraction) {
                frame.accept(fraction);
            }
        };
        if (duration.lessThanOrEqualTo(Duration.ZERO)) {
            frame.accept(1);
            return transition;
        }
        transition.play();
        return transition;
    }

    private static FadeTransition fadeTransition(Node node, Tier tier, boolean exiting, double from, double to) {
        FadeTransition fade = new FadeTransition(fade(tier, exiting), node);
        fade.setFromValue(from);
        fade.setToValue(to);
        fade.setInterpolator(tier == Tier.SCREEN ? Interpolator.LINEAR : exiting ? EXIT : ENTER);
        return fade;
    }
}
