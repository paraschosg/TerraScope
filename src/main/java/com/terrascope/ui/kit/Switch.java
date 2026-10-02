package com.terrascope.ui.kit;

import javafx.animation.Animation;
import javafx.geometry.Pos;
import javafx.scene.AccessibleRole;
import javafx.scene.control.ToggleButton;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

/**
 * The on/off switch of DESIGN §E ({@code ts-switch}): a 36 x 20 pill (n500 off, accent on), white
 * thumb moving in 150 ms, and the word "On" or "Off" beside it. A {@code ToggleButton}, so Space,
 * click and accessibility work as usual; {@code selectedProperty()} is the value. Give it an
 * accessible text naming the setting ({@link FormField} or the row label does). Use on the JavaFX thread.
 */
public final class Switch extends ToggleButton {

    private static final double TRAVEL = 16;

    private final Region thumb = new Region();
    private Animation moving;

    public Switch() {
        this(false);
    }

    public Switch(boolean on) {
        getStyleClass().add("ts-switch");
        setMnemonicParsing(false);
        setAccessibleRole(AccessibleRole.TOGGLE_BUTTON);
        thumb.getStyleClass().add("ts-switch-thumb");
        StackPane track = new StackPane(thumb);
        track.getStyleClass().add("ts-switch-track");
        track.setAlignment(Pos.CENTER_LEFT);
        setGraphic(track);
        setSelected(on);
        thumb.setTranslateX(on ? TRAVEL : 0);
        setText(on ? "On" : "Off");
        selectedProperty().addListener((obs, was, now) -> {
            setText(now ? "On" : "Off");
            if (moving != null) {
                moving.stop();
            }
            double from = thumb.getTranslateX();
            double to = now ? TRAVEL : 0;
            moving = Motion.tween(Motion.Tier.SMALL, false, f -> thumb.setTranslateX(from + (to - from) * f));
        });
    }
}
