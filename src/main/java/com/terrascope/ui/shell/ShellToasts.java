package com.terrascope.ui.shell;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.Notified;
import com.terrascope.core.Fx;
import com.terrascope.ui.kit.Buttons;
import com.terrascope.ui.kit.Icon;
import com.terrascope.ui.kit.Icons;
import com.terrascope.ui.kit.Motion;
import com.terrascope.ui.kit.Tone;
import javafx.animation.PauseTransition;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;
import javafx.util.Duration;
import org.kordamp.ikonli.javafx.FontIcon;

import java.time.Clock;
import java.util.ArrayList;
import java.util.List;

/**
 * Toasts of DESIGN §E: bottom right above the status bar, 360 wide, at most three (the oldest
 * leaves for a fourth). Info and success leave after six seconds (the timer waits while the
 * pointer is on the toast); warning and error stay until closed. Every toast is published as
 * {@code Notified} so that it also reaches Recent activity. Thread-safe: may be called from any
 * thread.
 */
public final class ShellToasts implements Toasts {

    public static final int MAX_SHOWN = 3;
    public static final Duration LINGER = Duration.seconds(6);

    private final VBox layer;
    private final EventBus events;
    private final Clock clock;
    private final List<Toast> shown = new ArrayList<>();
    private boolean disposed;

    /**
     * @param layer the shell's toast layer; toasts are added at its end
     */
    public ShellToasts(VBox layer, EventBus events, Clock clock) {
        this.layer = layer;
        this.events = events;
        this.clock = clock;
    }

    @Override
    public void info(String message) {
        post(Tone.INFO, "info", message, "");
    }

    @Override
    public void success(String message) {
        post(Tone.SUCCESS, "success", message, "");
    }

    @Override
    public void warning(String message) {
        post(Tone.WARNING, "warning", message, "");
    }

    @Override
    public void error(String message, String advice) {
        post(Tone.DANGER, "error", message, advice == null ? "" : advice);
    }

    /** Number of toasts on screen. JavaFX thread. */
    public int count() {
        return shown.size();
    }

    /** Removes every toast and stops their timers. JavaFX thread. */
    public void dispose() {
        disposed = true;
        for (Toast toast : List.copyOf(shown)) {
            toast.remove(false);
        }
    }

    private void post(Tone tone, String level, String message, String advice) {
        String text = message == null || message.isBlank() ? "Done." : message;
        events.publish(new Notified(level, text, advice, clock.instant()));
        Fx.run(() -> {
            if (!disposed) {
                show(tone, text, advice);
            }
        });
    }

    private void show(Tone tone, String message, String advice) {
        while (shown.size() >= MAX_SHOWN) {
            shown.getFirst().remove(false);
        }
        Toast toast = new Toast(tone, message, advice);
        shown.add(toast);
        layer.getChildren().add(toast.node);
        Motion.riseIn(toast.node, Motion.Tier.MEDIUM);
    }

    private final class Toast {
        final HBox node;
        final PauseTransition timer;

        Toast(Tone tone, String message, String advice) {
            Region bar = new Region();
            bar.getStyleClass().add("ts-toast-bar");
            FontIcon icon = Icons.of(tone.icon());
            icon.getStyleClass().add("ts-toast-icon");
            Label title = new Label(message);
            title.getStyleClass().add("ts-toast-title");
            title.setMinHeight(Region.USE_PREF_SIZE);
            VBox text = new VBox(title);
            text.getStyleClass().add("ts-toast-text");
            if (!advice.isBlank()) {
                Label more = new Label(advice);
                more.getStyleClass().add("ts-toast-message");
                more.setMinHeight(Region.USE_PREF_SIZE);
                text.getChildren().add(more);
            }
            HBox.setHgrow(text, Priority.ALWAYS);
            text.setMinWidth(0);
            Button close = Buttons.compact(Buttons.icon(Icon.X, "Dismiss"));
            close.setOnAction(e -> remove(true));
            HBox content = new HBox(icon, text, close);
            content.getStyleClass().add("ts-toast-content");
            content.setAlignment(Pos.TOP_LEFT);
            HBox.setHgrow(content, Priority.ALWAYS);
            node = new HBox(bar, content);
            node.getStyleClass().addAll("ts-toast", tone.styleClass());
            node.setMaxHeight(Region.USE_PREF_SIZE);
            node.setAccessibleRole(AccessibleRole.TEXT);
            node.setAccessibleText(message + (advice.isBlank() ? "" : " " + advice));
            if (tone == Tone.INFO || tone == Tone.SUCCESS) {
                timer = new PauseTransition(LINGER);
                timer.setOnFinished(e -> remove(true));
                node.setOnMouseEntered(e -> timer.pause());
                node.setOnMouseExited(e -> timer.playFromStart());
                timer.play();
            } else {
                timer = null;
            }
        }

        void remove(boolean animate) {
            if (!shown.remove(this)) {
                return;
            }
            if (timer != null) {
                timer.stop();
            }
            node.setMouseTransparent(true);
            if (animate && !Motion.reduced()) {
                Motion.fadeOut(node, Motion.Tier.MEDIUM, () -> layer.getChildren().remove(node));
            } else {
                layer.getChildren().remove(node);
            }
        }
    }
}
