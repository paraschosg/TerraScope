package com.terrascope.ui.nearby;

import com.terrascope.model.wifi.SignalActivity;
import com.terrascope.ui.kit.Palette;
import com.terrascope.ui.kit.StateMark;
import javafx.geometry.Insets;
import javafx.geometry.Pos;
import javafx.scene.canvas.Canvas;
import javafx.scene.canvas.GraphicsContext;
import javafx.scene.control.Label;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Priority;
import javafx.scene.layout.Region;
import javafx.scene.layout.VBox;

import java.time.Instant;
import java.util.function.Consumer;

/**
 * An experimental, coarse "is something moving near the Wi-Fi" readout for the connected network.
 * It plots the connected access point's signal strength over the last little while and, from how
 * much it jitters ({@link SignalActivity}), shows Quiet or Movement. It only ever reads the signal
 * strength this computer already has for its own link — it sends nothing — and it says nothing
 * about who or how many; it is not for safety or medical use. JavaFX thread only.
 */
final class SignalActivityPane extends VBox {

    private final SignalActivity activity = new SignalActivity();
    private final ToggleButton watch = new ToggleButton("Watch signal");
    private final Label stateLabel = StateMark.label(StateMark.Kind.IDLE, SignalActivity.State.UNKNOWN.label());
    private final Label meta = new Label();
    private final Canvas canvas = new Canvas(0, 56);
    private Consumer<Boolean> onWatch = on -> { };

    SignalActivityPane() {
        setSpacing(8);
        getStyleClass().add("ts-nearby-signal");
        Label title = new Label("SIGNAL ACTIVITY · EXPERIMENTAL");
        title.getStyleClass().add("ts-label");
        Label blurb = caption("A coarse read of movement from how much the signal to this network jitters. "
                + "It cannot tell who or how many, or sense a body; not for safety or medical use.");
        watch.selectedProperty().addListener((o, was, on) -> {
            if (on) {
                start();
            } else {
                stop();
            }
        });
        HBox head = new HBox(12, stateLabel, spacer(), watch);
        head.setAlignment(Pos.CENTER_LEFT);
        meta.getStyleClass().add("ts-caption");
        meta.setWrapText(true);
        meta.setMinHeight(Region.USE_PREF_SIZE);
        setFillWidth(true);
        setMinWidth(0);
        canvas.widthProperty().bind(widthProperty().subtract(24));
        canvas.widthProperty().addListener((o, was, now) -> draw());
        canvas.setManaged(true);
        VBox.setMargin(canvas, new Insets(2, 0, 0, 0));
        getChildren().addAll(title, head, canvas, meta, blurb);
        render();
    }

    /** Called with true when watching starts and false when it stops, to drive the sampler. */
    void setOnWatch(Consumer<Boolean> onWatch) {
        this.onWatch = onWatch == null ? on -> { } : onWatch;
    }

    boolean watching() {
        return watch.isSelected();
    }

    /** Feeds one signal strength reading. Ignored while not watching. */
    void sample(Instant at, int dbm) {
        if (!watch.isSelected()) {
            return;
        }
        activity.add(at, dbm);
        render();
    }

    void start() {
        if (!watch.isSelected()) {
            watch.setSelected(true);
            return;
        }
        activity.clear();
        render();
        onWatch.accept(true);
    }

    void stop() {
        if (watch.isSelected()) {
            watch.setSelected(false);
            return;
        }
        onWatch.accept(false);
        render();
    }

    private void render() {
        SignalActivity.State state = activity.state();
        StateMark.Kind kind = switch (state) {
            case UNKNOWN -> StateMark.Kind.IDLE;
            case QUIET -> StateMark.Kind.ON;
            case MOVEMENT -> StateMark.Kind.ACTIVE;
        };
        StateMark.update(stateLabel, kind, state.label());
        if (!watch.isSelected()) {
            meta.setText("Press Watch signal to begin. Nothing is sent; only this link's own signal is read.");
        } else if (activity.sampleCount() < SignalActivity.MIN_SAMPLES) {
            meta.setText("Listening… " + activity.sampleCount() + " readings");
        } else {
            meta.setText(activity.latestDbm() + " dBm now · jitter " + String.format(java.util.Locale.ROOT, "%.1f",
                    activity.disturbanceDb()) + " dB · " + activity.disturbanceIndex() + " / 100");
        }
        draw();
    }

    private void draw() {
        double w = canvas.getWidth();
        double h = canvas.getHeight();
        GraphicsContext g = canvas.getGraphicsContext2D();
        g.clearRect(0, 0, w, h);
        g.setFill(Palette.SUNKEN);
        g.fillRoundRect(0, 0, w, h, 6, 6);
        int[] series = activity.series();
        if (w <= 0 || series.length < 2) {
            return;
        }
        int min = -90;
        int max = -30;
        for (int dbm : series) {
            min = Math.min(min, dbm);
            max = Math.max(max, dbm);
        }
        double pad = 6;
        double span = Math.max(1, max - min);
        double stepX = (w - 2 * pad) / (series.length - 1);
        boolean moving = activity.state() == SignalActivity.State.MOVEMENT;
        g.setStroke(moving ? Palette.ACCENT_MARK : Palette.SUCCESS);
        g.setLineWidth(1.6);
        g.beginPath();
        for (int i = 0; i < series.length; i++) {
            double x = pad + i * stepX;
            double y = pad + (h - 2 * pad) * (1 - (series[i] - min) / span);
            if (i == 0) {
                g.moveTo(x, y);
            } else {
                g.lineTo(x, y);
            }
        }
        g.stroke();
    }

    private static Label caption(String text) {
        Label label = new Label(text);
        label.getStyleClass().add("ts-caption");
        label.setWrapText(true);
        label.setMinHeight(Region.USE_PREF_SIZE);
        return label;
    }

    private static Region spacer() {
        Region spacer = new Region();
        HBox.setHgrow(spacer, Priority.ALWAYS);
        return spacer;
    }

    // For tests -----------------------------------------------------------------------------------

    String stateText() {
        return activity.state().label();
    }

    SignalActivity activity() {
        return activity;
    }
}
