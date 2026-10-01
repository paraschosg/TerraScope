package com.terrascope.fx3d.kit;

import javafx.beans.value.ObservableValue;
import javafx.scene.Node;
import javafx.scene.Scene;
import javafx.stage.Stage;
import javafx.stage.Window;
import javafx.util.Subscription;

import java.util.function.Consumer;

/**
 * Tells whether a node can be seen: it is in a scene, the scene is in a window, the window is
 * showing and, if it is a stage, not minimised.
 *
 * <p>Why it matters: the toolkit holds every running {@code AnimationTimer}, so a scene that
 * left the screen but still animates can never be collected, and a minimised window is not
 * throttled by the display, so animating in it burns a processor core.
 *
 * <p>The chain of observables follows the node from scene to scene and from window to window and
 * leaves no listener on a scene or window the node has left.
 */
public final class AnimationGate {

    private final ObservableValue<Boolean> onScreen;
    private Subscription subscription;

    /**
     * @param listener told at once whether the node can be seen now, and again on every change
     */
    public AnimationGate(Node node, Consumer<Boolean> listener) {
        ObservableValue<Window> window = node.sceneProperty().flatMap(Scene::windowProperty);
        ObservableValue<Boolean> showing = window.flatMap(Window::showingProperty).orElse(false);
        ObservableValue<Boolean> minimised = window
                .flatMap(w -> w instanceof Stage stage ? stage.iconifiedProperty() : null)
                .orElse(false);
        onScreen = showing.flatMap(isShowing -> minimised.map(isMinimised -> isShowing && !isMinimised))
                .orElse(false);
        subscription = onScreen.subscribe(listener::accept);
    }

    public boolean onScreen() {
        return subscription != null && Boolean.TRUE.equals(onScreen.getValue());
    }

    /** Stops watching for good. */
    public void close() {
        if (subscription != null) {
            subscription.unsubscribe();
            subscription = null;
        }
    }
}
