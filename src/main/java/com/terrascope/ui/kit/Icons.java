package com.terrascope.ui.kit;

import javafx.scene.AccessibleRole;
import org.kordamp.ikonli.javafx.FontIcon;

/**
 * The only place that creates Ikonli {@link FontIcon}s. Colour and size come from the theme
 * ({@code -ts-icon}, 16 px; 20 px in navigation, toolbars and icon-only buttons; 32 px in empty
 * states); pass a size only where the theme cannot know it. Icons are decorative: the accessible
 * text belongs to the control that carries them. Create nodes on the JavaFX thread.
 */
public final class Icons {

    private Icons() {
    }

    public static FontIcon of(Icon icon) {
        FontIcon node = new FontIcon(icon.literal());
        node.setAccessibleRole(AccessibleRole.IMAGE_VIEW);
        node.setFocusTraversable(false);
        node.setMouseTransparent(true);
        return node;
    }

    /** With a fixed size that CSS does not override. */
    public static FontIcon of(Icon icon, int size) {
        FontIcon node = of(icon);
        String style = node.getStyle() == null ? "" : node.getStyle().strip();
        node.setStyle(style + (style.isEmpty() || style.endsWith(";") ? "" : ";") + "-fx-icon-size: " + size + ";");
        return node;
    }
}
