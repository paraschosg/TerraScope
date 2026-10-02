package com.terrascope.terminal;

import javafx.embed.swing.SwingNode;
import javafx.event.EventHandler;
import javafx.stage.Window;
import javafx.stage.WindowEvent;

import java.lang.System.Logger.Level;
import java.lang.reflect.Field;

/**
 * Lets a SwingNode that is no longer used be collected while its window stays open.
 *
 * <p>JavaFX 25 puts a {@code WINDOW_HIDDEN} handler of every SwingNode that had content onto the
 * window it was shown in, and takes it away only when the window hides. Until then the window
 * keeps the SwingNode, and through it the image of its Swing frame (about 4 MB for a terminal of
 * 900 by 560 pixels), alive: a long-lived main window would gather one such node for every
 * terminal ever closed. The handler and the window are private fields of {@link SwingNode}, so
 * they are reached by reflection, which works while JavaFX is on the class path; where it does
 * not, nothing is changed and the node stays until its window hides.
 */
final class SwingNodeRelease {

    private SwingNodeRelease() {
    }

    /**
     * Takes the handler of {@code node} off its window. Call on the JavaFX thread once the node's
     * content has been set to null, which is the only way to put the handler back.
     */
    @SuppressWarnings("unchecked")
    static void forgetWindow(SwingNode node) {
        try {
            Field windowField = SwingNode.class.getDeclaredField("hWindow");
            Field handlerField = SwingNode.class.getDeclaredField("windowHiddenHandler");
            windowField.setAccessible(true);
            handlerField.setAccessible(true);
            if (windowField.get(node) instanceof Window window
                    && handlerField.get(node) instanceof EventHandler<?> handler) {
                window.removeEventHandler(WindowEvent.WINDOW_HIDDEN, (EventHandler<? super WindowEvent>) handler);
                windowField.set(node, null);
            }
        } catch (ReflectiveOperationException | RuntimeException e) {
            System.getLogger(SwingNodeRelease.class.getName())
                    .log(Level.DEBUG, "A closed terminal stays in memory until its window hides", e);
        }
    }
}
