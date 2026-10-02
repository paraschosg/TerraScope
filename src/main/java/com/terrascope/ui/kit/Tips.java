package com.terrascope.ui.kit;

import javafx.scene.Node;
import javafx.scene.control.Tooltip;
import javafx.util.Duration;

/**
 * Tooltips as DESIGN §E wants them: n800 surface, 12 px, wrapped at 320 px, 500 ms delay. A
 * tooltip repeats what is on screen or names an icon; nothing is reachable only through one.
 * Call on the JavaFX thread.
 */
public final class Tips {

    public static final double MAX_WIDTH = 320;

    private Tips() {
    }

    public static Tooltip create(String text) {
        Tooltip tip = new Tooltip(text);
        tip.setWrapText(true);
        tip.setMaxWidth(MAX_WIDTH);
        tip.setShowDelay(Duration.millis(500));
        tip.setHideDelay(Duration.millis(100));
        return tip;
    }

    /** Installs (or replaces) the tooltip of {@code node}; blank text removes it. */
    public static void install(Node node, String text) {
        Object previous = node.getProperties().get(Tips.class);
        if (previous instanceof Tooltip old) {
            Tooltip.uninstall(node, old);
            node.getProperties().remove(Tips.class);
        }
        if (text == null || text.isBlank()) {
            return;
        }
        Tooltip tip = create(text);
        Tooltip.install(node, tip);
        node.getProperties().put(Tips.class, tip);
    }
}
