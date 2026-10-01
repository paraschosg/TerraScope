package com.terrascope.fx3d.kit;

import javafx.event.EventHandler;
import javafx.scene.Node;
import javafx.scene.input.MouseButton;
import javafx.scene.input.MouseEvent;
import javafx.scene.input.ScrollEvent;

/**
 * Turns the mouse events of a node into what a scene needs to know: where the pointer rests,
 * clicks that were not drags, drags of the primary button and steps of the wheel.
 */
public final class PointerTracker {

    /** Called on the JavaFX thread. Coordinates are local to the tracked node. */
    public interface Listener {

        /** @param picked the node under the pointer as JavaFX picked it, or null */
        void rests(double x, double y, Node picked);

        /** The pointer left the node. */
        void left();

        /** @param clicks 1 for a click, 2 for the second click of a double-click */
        void clicked(double x, double y, Node picked, int clicks);

        void dragged(double right, double down);

        /**
         * @param notches positive = wheel turned away from the user
         * @return true when the scene used the wheel; otherwise whatever lies under the scene gets it
         */
        boolean scrolled(double notches);
    }

    /** What one step of a mouse wheel reports on Windows. */
    private static final double DELTA_PER_NOTCH = 40;

    private final Node source;
    private final Listener listener;
    private boolean dragging;
    private double lastX;
    private double lastY;

    private final EventHandler<MouseEvent> onMoved = this::moved;
    private final EventHandler<MouseEvent> onExited = event -> exited();
    private final EventHandler<MouseEvent> onPressed = this::pressed;
    private final EventHandler<MouseEvent> onDragged = this::dragged;
    private final EventHandler<MouseEvent> onReleased = event -> dragging = false;
    private final EventHandler<MouseEvent> onClicked = this::clicked;
    private final EventHandler<ScrollEvent> onScroll = this::scrolled;

    public PointerTracker(Node source, Listener listener) {
        this.source = source;
        this.listener = listener;
        source.addEventHandler(MouseEvent.MOUSE_MOVED, onMoved);
        source.addEventHandler(MouseEvent.MOUSE_EXITED, onExited);
        source.addEventHandler(MouseEvent.MOUSE_PRESSED, onPressed);
        source.addEventHandler(MouseEvent.MOUSE_DRAGGED, onDragged);
        source.addEventHandler(MouseEvent.MOUSE_RELEASED, onReleased);
        source.addEventHandler(MouseEvent.MOUSE_CLICKED, onClicked);
        source.addEventHandler(ScrollEvent.SCROLL, onScroll);
    }

    /** Removes every handler from the node. */
    public void close() {
        source.removeEventHandler(MouseEvent.MOUSE_MOVED, onMoved);
        source.removeEventHandler(MouseEvent.MOUSE_EXITED, onExited);
        source.removeEventHandler(MouseEvent.MOUSE_PRESSED, onPressed);
        source.removeEventHandler(MouseEvent.MOUSE_DRAGGED, onDragged);
        source.removeEventHandler(MouseEvent.MOUSE_RELEASED, onReleased);
        source.removeEventHandler(MouseEvent.MOUSE_CLICKED, onClicked);
        source.removeEventHandler(ScrollEvent.SCROLL, onScroll);
    }

    private void moved(MouseEvent event) {
        listener.rests(event.getX(), event.getY(), event.getPickResult().getIntersectedNode());
    }

    private void exited() {
        if (!dragging) {
            listener.left();
        }
    }

    private void pressed(MouseEvent event) {
        if (event.getButton() != MouseButton.PRIMARY) {
            return;
        }
        dragging = true;
        lastX = event.getSceneX();
        lastY = event.getSceneY();
    }

    private void dragged(MouseEvent event) {
        if (!dragging) {
            return;
        }
        double right = event.getSceneX() - lastX;
        double down = event.getSceneY() - lastY;
        lastX = event.getSceneX();
        lastY = event.getSceneY();
        if (right != 0 || down != 0) {
            listener.dragged(right, down);
        }
    }

    private void clicked(MouseEvent event) {
        if (event.getButton() != MouseButton.PRIMARY || !event.isStillSincePress()) {
            return;
        }
        listener.clicked(event.getX(), event.getY(), event.getPickResult().getIntersectedNode(),
                event.getClickCount());
    }

    private void scrolled(ScrollEvent event) {
        if (event.getDeltaY() == 0) {
            return;
        }
        if (listener.scrolled(event.getDeltaY() / DELTA_PER_NOTCH)) {
            event.consume();
        }
    }
}
