package com.terrascope.ui.kit;

import javafx.animation.Animation;
import javafx.beans.property.BooleanProperty;
import javafx.beans.property.SimpleBooleanProperty;
import javafx.geometry.Side;
import javafx.scene.Node;
import javafx.scene.control.Button;
import javafx.scene.control.Label;
import javafx.scene.layout.BorderPane;
import javafx.scene.layout.HBox;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;
import javafx.scene.shape.Rectangle;

/**
 * A side panel that opens beside the content, never over it (detail drawers of Scanner, Capture,
 * Topology, History). Opening animates its width over 220 ms (exit 0.75 x), instant with reduced
 * motion. Put it in the {@code right} (or {@code left}) of a {@code BorderPane} or at the end of
 * an {@code HBox}. A hairline separates it from the content; with a title it gets a header with
 * an x that closes it. Use on the JavaFX thread.
 */
public final class Drawer extends StackPane {

    private final double width;
    private final BooleanProperty open = new SimpleBooleanProperty(this, "open", false);
    private final BorderPane frame = new BorderPane();
    private final Label title = new Label();
    private double shown;
    private Animation moving;

    /**
     * @param side   where it sits; decides on which edge the hairline is
     * @param width  open width in px (DESIGN: 340 or 360)
     * @param title  header title, or null for no header
     */
    public Drawer(Side side, double width, String title, Node content) {
        this.width = width;
        getStyleClass().addAll("ts-drawer", side == Side.LEFT ? "ts-side-left" : "ts-side-right");
        if (content != null) {
            content.getStyleClass().add("ts-drawer-body");
        }
        frame.setCenter(content);
        frame.setMinWidth(width);
        frame.setPrefWidth(width);
        frame.setMaxWidth(width);
        if (title != null) {
            this.title.setText(title);
            this.title.getStyleClass().add("ts-section");
            this.title.setMinWidth(0);
            this.title.setMaxWidth(Double.MAX_VALUE);
            HBox.setHgrow(this.title, javafx.scene.layout.Priority.ALWAYS);
            Button close = Buttons.icon(Icon.X, "Close panel");
            close.setOnAction(e -> setOpen(false));
            HBox header = new HBox(this.title, close);
            header.getStyleClass().add("ts-drawer-header");
            frame.setTop(header);
        }
        getChildren().add(frame);
        setAlignment(side == Side.LEFT ? javafx.geometry.Pos.TOP_RIGHT : javafx.geometry.Pos.TOP_LEFT);
        Rectangle clip = new Rectangle();
        clip.widthProperty().bind(widthProperty());
        clip.heightProperty().bind(heightProperty());
        setClip(clip);
        apply(0);
        open.addListener((obs, was, now) -> animate(now));
    }

    public BooleanProperty openProperty() {
        return open;
    }

    public boolean isOpen() {
        return open.get();
    }

    public void setOpen(boolean value) {
        open.set(value);
    }

    public void toggle() {
        open.set(!open.get());
    }

    public void setTitle(String text) {
        title.setText(text);
    }

    /** Replaces the body; it gets the {@code ts-drawer-body} padding (16) unless it removes that class. */
    public void setContent(Node content) {
        if (content != null && !content.getStyleClass().contains("ts-drawer-body")) {
            content.getStyleClass().add("ts-drawer-body");
        }
        frame.setCenter(content);
    }

    private void animate(boolean opening) {
        if (moving != null) {
            moving.stop();
        }
        double from = shown;
        double to = opening ? width : 0;
        if (opening) {
            setVisible(true);
            setManaged(true);
        }
        moving = Motion.tween(Motion.Tier.MEDIUM, !opening, f -> apply(from + (to - from) * f));
    }

    private void apply(double w) {
        shown = w;
        setMinWidth(w);
        setPrefWidth(w);
        setMaxWidth(w);
        boolean visible = w > 0.5;
        setVisible(visible);
        setManaged(visible);
        frame.setMouseTransparent(!visible);
        if (!visible) {
            setMinWidth(0);
        }
        setMinHeight(0);
        setMaxHeight(Region.USE_COMPUTED_SIZE);
    }
}
