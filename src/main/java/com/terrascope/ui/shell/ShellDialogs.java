package com.terrascope.ui.shell;

import com.terrascope.core.Fx;
import com.terrascope.core.Subscription;
import com.terrascope.ui.kit.Motion;
import javafx.beans.value.ChangeListener;
import javafx.geometry.Pos;
import javafx.scene.Node;
import javafx.scene.Parent;
import javafx.scene.Scene;
import javafx.scene.control.Button;
import javafx.scene.control.ButtonBase;
import javafx.scene.control.TextArea;
import javafx.scene.input.KeyCode;
import javafx.scene.input.KeyEvent;
import javafx.scene.input.MouseEvent;
import javafx.scene.layout.Region;
import javafx.scene.layout.StackPane;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

/**
 * In-scene modal dialogs (DESIGN §E): a scrim over the whole window, the dialog centred on it,
 * focus trapped inside (Tab and Shift+Tab cycle), Enter fires the default button, Esc fires the
 * cancel button or closes when allowed, a click on the scrim counts as Esc, and focus returns to
 * where it was when the dialog closes. Dialogs stack; only the top one takes input. Showing the
 * same content twice returns the handle it already has. JavaFX thread only.
 */
public final class ShellDialogs implements Dialogs {

    private final StackPane layer;
    private final Region scrim = new Region();
    private final List<Open> open = new ArrayList<>();
    private ChangeListener<Node> focusGuard;
    private Scene guardedScene;

    /** @param layer the shell's dialog layer, above everything else; managed by this class */
    public ShellDialogs(StackPane layer) {
        this.layer = layer;
        scrim.getStyleClass().add("ts-scrim");
        scrim.setOnMouseClicked(this::scrimClicked);
        layer.setAlignment(Pos.CENTER);
        layer.setVisible(false);
        layer.setPickOnBounds(true);
        layer.addEventFilter(KeyEvent.KEY_PRESSED, this::keyPressed);
    }

    @Override
    public Subscription show(Node content, boolean closeOnEscape) {
        Fx.requireFxThread();
        for (Open existing : open) {
            if (existing.content == content) {
                return existing;
            }
        }
        Scene scene = layer.getScene();
        Node previousFocus = scene == null ? null : scene.getFocusOwner();
        Open dialog = new Open(content, closeOnEscape, previousFocus);
        open.add(dialog);
        if (content instanceof Region region) {
            region.setMaxSize(Region.USE_PREF_SIZE, Region.USE_PREF_SIZE);
        }
        layer.getChildren().remove(scrim);
        layer.getChildren().add(scrim);
        layer.getChildren().add(content);
        layer.setVisible(true);
        guardFocus(scene);
        if (open.size() == 1) {
            Motion.fadeIn(scrim, Motion.Tier.MEDIUM);
        }
        Motion.riseIn(content, Motion.Tier.MEDIUM);
        Fx.later(() -> focusFirst(dialog));
        return dialog;
    }

    /** True while at least one dialog is open. */
    public boolean isOpen() {
        return !open.isEmpty();
    }

    /** The content of the dialog on top, if any. */
    public Optional<Node> top() {
        return open.isEmpty() ? Optional.empty() : Optional.of(open.getLast().content);
    }

    /** Closes every dialog, newest first. */
    public void closeAll() {
        for (Open dialog : List.copyOf(open).reversed()) {
            dialog.close();
        }
    }

    private void closeDialog(Open dialog) {
        if (!open.remove(dialog)) {
            return;
        }
        layer.getChildren().remove(dialog.content);
        dialog.content.setOpacity(1);
        dialog.content.setTranslateY(0);
        if (open.isEmpty()) {
            layer.getChildren().remove(scrim);
            layer.setVisible(false);
            unguardFocus();
        } else {
            layer.getChildren().remove(scrim);
            int index = layer.getChildren().indexOf(open.getLast().content);
            layer.getChildren().add(Math.max(0, index), scrim);
        }
        Node back = dialog.previousFocus;
        if (back != null && back.getScene() != null && back.isVisible() && !back.isDisabled()) {
            back.requestFocus();
        } else if (!open.isEmpty()) {
            focusFirst(open.getLast());
        }
    }

    private void keyPressed(KeyEvent event) {
        if (open.isEmpty()) {
            return;
        }
        Open top = open.getLast();
        KeyCode code = event.getCode();
        if (code == KeyCode.TAB) {
            event.consume();
            moveFocus(top, event.isShiftDown() ? -1 : 1);
        } else if (code == KeyCode.ESCAPE) {
            event.consume();
            escape(top);
        } else if (code == KeyCode.ENTER && !event.isShortcutDown() && !event.isAltDown()) {
            Node focus = layer.getScene() == null ? null : layer.getScene().getFocusOwner();
            if (focus instanceof TextArea) {
                return;
            }
            event.consume();
            if (focus instanceof ButtonBase button && isInside(button, top.content)) {
                button.fire();
            } else {
                findButton(top.content, true).ifPresent(Button::fire);
            }
        }
    }

    private void scrimClicked(MouseEvent event) {
        if (!open.isEmpty()) {
            escape(open.getLast());
        }
        event.consume();
    }

    private void escape(Open top) {
        if (!top.closeOnEscape) {
            return;
        }
        Optional<Button> cancel = findButton(top.content, false);
        if (cancel.isPresent() && !cancel.get().isDisabled()) {
            cancel.get().fire();
            if (open.contains(top)) {
                top.close();
            }
        } else {
            top.close();
        }
    }

    private void moveFocus(Open top, int step) {
        List<Node> focusable = new ArrayList<>();
        collectFocusable(top.content, focusable);
        if (focusable.isEmpty()) {
            top.content.requestFocus();
            return;
        }
        Node focus = layer.getScene() == null ? null : layer.getScene().getFocusOwner();
        int index = focusable.indexOf(focus);
        int next = index < 0 ? (step > 0 ? 0 : focusable.size() - 1)
                : Math.floorMod(index + step, focusable.size());
        Node target = focusable.get(next);
        target.requestFocus();
    }

    private void focusFirst(Open dialog) {
        if (!open.contains(dialog)) {
            return;
        }
        List<Node> focusable = new ArrayList<>();
        collectFocusable(dialog.content, focusable);
        Node first = focusable.stream()
                .filter(n -> n instanceof javafx.scene.control.TextInputControl
                        || n instanceof javafx.scene.control.CheckBox)
                .findFirst()
                .orElse(findButton(dialog.content, true).filter(b -> !b.isDisabled()).map(b -> (Node) b)
                        .orElse(focusable.isEmpty() ? dialog.content : focusable.getFirst()));
        first.requestFocus();
    }

    private void guardFocus(Scene scene) {
        if (scene == null || guardedScene == scene) {
            return;
        }
        unguardFocus();
        guardedScene = scene;
        focusGuard = (obs, was, now) -> {
            if (open.isEmpty() || now == null) {
                return;
            }
            Node top = open.getLast().content;
            if (!isInside(now, top)) {
                Fx.later(() -> {
                    if (!open.isEmpty() && open.getLast().content == top) {
                        focusFirst(open.getLast());
                    }
                });
            }
        };
        scene.focusOwnerProperty().addListener(focusGuard);
    }

    private void unguardFocus() {
        if (guardedScene != null && focusGuard != null) {
            guardedScene.focusOwnerProperty().removeListener(focusGuard);
        }
        guardedScene = null;
        focusGuard = null;
    }

    private static boolean isInside(Node node, Node ancestor) {
        for (Node n = node; n != null; n = n.getParent()) {
            if (n == ancestor) {
                return true;
            }
        }
        return false;
    }

    private static void collectFocusable(Node node, List<Node> out) {
        if (!node.isVisible() || node.isDisabled()) {
            return;
        }
        if (node.isFocusTraversable()) {
            out.add(node);
        }
        if (node instanceof Parent parent && !(node instanceof javafx.scene.control.Control control && control.getSkin() != null
                && !(node instanceof javafx.scene.control.ScrollPane))) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                collectFocusable(child, out);
            }
        }
    }

    /** The default ({@code true}) or cancel button inside {@code root}. */
    private static Optional<Button> findButton(Node root, boolean defaultButton) {
        if (root instanceof Button button && (defaultButton ? button.isDefaultButton() : button.isCancelButton())
                && button.isVisible()) {
            return Optional.of(button);
        }
        if (root instanceof Parent parent) {
            for (Node child : parent.getChildrenUnmodifiable()) {
                Optional<Button> found = findButton(child, defaultButton);
                if (found.isPresent()) {
                    return found;
                }
            }
        }
        return Optional.empty();
    }

    private final class Open implements Subscription {
        final Node content;
        final boolean closeOnEscape;
        final Node previousFocus;

        Open(Node content, boolean closeOnEscape, Node previousFocus) {
            this.content = content;
            this.closeOnEscape = closeOnEscape;
            this.previousFocus = previousFocus;
        }

        @Override
        public void close() {
            Fx.run(() -> closeDialog(this));
        }
    }
}
