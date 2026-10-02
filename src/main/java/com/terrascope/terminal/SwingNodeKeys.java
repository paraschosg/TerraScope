package com.terrascope.terminal;

import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;

/**
 * Repairs the key events a {@code SwingNode} hands to Swing.
 *
 * <p>A SwingNode builds the AWT {@code KEY_PRESSED} event from the text of the JavaFX key event,
 * which is the unmodified character: "c" for Ctrl+C, nothing for Esc. A native AWT window
 * delivers the control character instead (0x03, 0x1B), and the terminal emulator relies on that:
 * it sends control characters from {@code KEY_PRESSED} only. Unrepaired, Ctrl+C, Ctrl+D, Ctrl+R,
 * Ctrl+Z and Esc never reach the shell.
 */
final class SwingNodeKeys {

    private static final char ESCAPE = 0x1B;

    private SwingNodeKeys() {
    }

    /**
     * Gives a {@code KEY_PRESSED} event the character a native window would have given it. Other
     * events, and Ctrl together with Alt — which is how AltGr arrives on many keyboard layouts —
     * are left as they are.
     */
    static void normalize(KeyEvent event) {
        if (event.getID() != KeyEvent.KEY_PRESSED) {
            return;
        }
        char character = characterFor(event.getKeyCode(), event.getModifiersEx(), event.getKeyChar());
        if (character != event.getKeyChar()) {
            event.setKeyChar(character);
        }
    }

    /**
     * The character a pressed key carries.
     *
     * @param keyCode   an AWT virtual key code, {@code KeyEvent.VK_*}
     * @param modifiers extended modifiers, {@code InputEvent.*_DOWN_MASK}
     * @param given     the character the SwingNode put into the event
     */
    static char characterFor(int keyCode, int modifiers, char given) {
        if (keyCode == KeyEvent.VK_ESCAPE) {
            return ESCAPE;
        }
        boolean control = (modifiers & InputEvent.CTRL_DOWN_MASK) != 0;
        boolean alt = (modifiers & (InputEvent.ALT_DOWN_MASK | InputEvent.ALT_GRAPH_DOWN_MASK)) != 0;
        if (!control || alt) {
            return given;
        }
        if (keyCode >= KeyEvent.VK_A && keyCode <= KeyEvent.VK_Z) {
            return (char) (keyCode - KeyEvent.VK_A + 1);
        }
        return switch (keyCode) {
            case KeyEvent.VK_OPEN_BRACKET -> ESCAPE;
            case KeyEvent.VK_BACK_SLASH -> (char) 0x1C;
            case KeyEvent.VK_CLOSE_BRACKET -> (char) 0x1D;
            default -> given;
        };
    }
}
