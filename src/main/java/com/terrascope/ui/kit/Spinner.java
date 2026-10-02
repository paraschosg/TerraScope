package com.terrascope.ui.kit;

import javafx.animation.Animation;
import javafx.animation.Interpolator;
import javafx.animation.RotateTransition;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.beans.value.ObservableValue;
import javafx.scene.Scene;
import javafx.scene.AccessibleRole;
import javafx.scene.Group;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Arc;
import javafx.scene.shape.ArcType;
import javafx.scene.shape.Circle;
import javafx.scene.shape.StrokeLineCap;
import javafx.stage.Window;
import javafx.util.Duration;

/**
 * The 16 px busy mark of DESIGN §E: an n300 ring with an accent-mark arc turning once per 900 ms.
 * Always beside words ("Loading devices"); use {@link LoadingIndicator} for the pair.
 *
 * <p>The arc turns only while the spinner is in a showing window and motion is not reduced, so a
 * hidden spinner never keeps a timer (or its view) alive. Create on the JavaFX thread.
 */
public final class Spinner extends StackPane {

    private static final ObservableValue<Boolean> ALWAYS_FALSE = new SimpleBooleanProperty(false);

    private final RotateTransition turn;
    @SuppressWarnings({"FieldCanBeLocal", "unused"})
    private final ObservableValue<Boolean> running;

    public Spinner() {
        this(16);
    }

    public Spinner(double size) {
        double stroke = Math.max(2, size / 8);
        double radius = (size - stroke) / 2;
        Circle ring = new Circle(radius);
        ring.getStyleClass().add("ts-spinner-ring");
        ring.setStrokeWidth(stroke);
        Arc arc = new Arc(0, 0, radius, radius, 90, -100);
        arc.setType(ArcType.OPEN);
        arc.getStyleClass().add("ts-spinner-arc");
        arc.setStrokeWidth(stroke);
        arc.setStrokeLineCap(StrokeLineCap.ROUND);
        Group arcGroup = new Group(arc);
        Group shapes = new Group(ring, arcGroup);
        getChildren().add(shapes);
        getStyleClass().add("ts-spinner");
        setMinSize(size, size);
        setPrefSize(size, size);
        setMaxSize(size, size);
        setAccessibleRole(AccessibleRole.PROGRESS_INDICATOR);
        setAccessibleText("Working");
        setMouseTransparent(true);

        turn = new RotateTransition(Duration.millis(900), arcGroup);
        turn.setByAngle(360);
        turn.setCycleCount(Animation.INDEFINITE);
        turn.setInterpolator(Interpolator.LINEAR);

        ObservableValue<Boolean> running = sceneProperty()
                .flatMap(Scene::windowProperty)
                .flatMap(Window::showingProperty)
                .flatMap(shown -> shown ? Motion.reducedProperty().map(reduced -> !Motion.reduced()) : ALWAYS_FALSE)
                .orElse(false);
        running.addListener((obs, was, now) -> update(now));
        update(running.getValue());
        this.running = running;
    }

    private void update(boolean run) {
        if (run) {
            turn.play();
        } else {
            turn.stop();
        }
    }
}
