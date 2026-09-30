package com.terrascope.terminal;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;

import javax.swing.JPanel;
import java.awt.event.InputEvent;
import java.awt.event.KeyEvent;
import java.util.stream.Stream;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.params.provider.Arguments.arguments;

/** Key events as a SwingNode delivers them, and what the terminal makes of them. */
class SwingNodeKeysTest {

    private static final int NONE = 0;
    private static final int CTRL = InputEvent.CTRL_DOWN_MASK;
    private static final int SHIFT = InputEvent.SHIFT_DOWN_MASK;
    private static final int ALT = InputEvent.ALT_DOWN_MASK;
    private static final int ALT_GRAPH = InputEvent.ALT_GRAPH_DOWN_MASK;
    private static final char NO_CHARACTER = KeyEvent.CHAR_UNDEFINED;

    static Stream<Arguments> pressedKeys() {
        return Stream.of(
                arguments("Ctrl+C interrupts", KeyEvent.VK_C, CTRL, 'c', (char) 0x03),
                arguments("Ctrl+A", KeyEvent.VK_A, CTRL, 'a', (char) 0x01),
                arguments("Ctrl+D", KeyEvent.VK_D, CTRL, 'd', (char) 0x04),
                arguments("Ctrl+L", KeyEvent.VK_L, CTRL, 'l', (char) 0x0C),
                arguments("Ctrl+R", KeyEvent.VK_R, CTRL, 'r', (char) 0x12),
                arguments("Ctrl+Z", KeyEvent.VK_Z, CTRL, 'z', (char) 0x1A),
                arguments("Ctrl+Shift+C keeps being a control character", KeyEvent.VK_C, CTRL | SHIFT, 'C', (char) 0x03),
                arguments("Ctrl+[ is Esc", KeyEvent.VK_OPEN_BRACKET, CTRL, '[', (char) 0x1B),
                arguments("Ctrl+\\", KeyEvent.VK_BACK_SLASH, CTRL, '\\', (char) 0x1C),
                arguments("Ctrl+]", KeyEvent.VK_CLOSE_BRACKET, CTRL, ']', (char) 0x1D),
                arguments("Esc", KeyEvent.VK_ESCAPE, NONE, NO_CHARACTER, (char) 0x1B),
                arguments("Esc without any character", KeyEvent.VK_ESCAPE, NONE, (char) 0, (char) 0x1B),
                arguments("Shift+Esc", KeyEvent.VK_ESCAPE, SHIFT, NO_CHARACTER, (char) 0x1B),
                arguments("a letter stays", KeyEvent.VK_C, NONE, 'c', 'c'),
                arguments("a capital stays", KeyEvent.VK_C, SHIFT, 'C', 'C'),
                arguments("a digit stays", KeyEvent.VK_7, NONE, '7', '7'),
                arguments("Ctrl+digit stays", KeyEvent.VK_7, CTRL, '7', '7'),
                arguments("Enter stays", KeyEvent.VK_ENTER, NONE, '\n', '\n'),
                arguments("Tab stays", KeyEvent.VK_TAB, NONE, '\t', '\t'),
                arguments("arrow up stays", KeyEvent.VK_UP, NONE, NO_CHARACTER, NO_CHARACTER),
                arguments("Ctrl+Alt+Q is AltGr+Q and stays", KeyEvent.VK_Q, CTRL | ALT, '@', '@'),
                arguments("AltGr+E stays", KeyEvent.VK_E, CTRL | ALT_GRAPH, '€', '€'),
                arguments("Alt+C stays", KeyEvent.VK_C, ALT, 'c', 'c'));
    }

    @ParameterizedTest(name = "{0}")
    @MethodSource("pressedKeys")
    void aPressedKeyCarriesTheCharacterOfANativeWindow(String name, int keyCode, int modifiers, char given,
                                                       char expected) {
        assertEquals(expected, SwingNodeKeys.characterFor(keyCode, modifiers, given));

        KeyEvent pressed = event(KeyEvent.KEY_PRESSED, keyCode, modifiers, given);
        SwingNodeKeys.normalize(pressed);
        assertEquals(expected, pressed.getKeyChar());
        assertEquals(keyCode, pressed.getKeyCode());
        assertEquals(modifiers, pressed.getModifiersEx());
    }

    @Test
    void typedAndReleasedKeysAreLeftAlone() {
        KeyEvent typed = event(KeyEvent.KEY_TYPED, KeyEvent.VK_UNDEFINED, CTRL, 'c');
        SwingNodeKeys.normalize(typed);
        assertEquals('c', typed.getKeyChar());

        KeyEvent released = event(KeyEvent.KEY_RELEASED, KeyEvent.VK_C, CTRL, 'c');
        SwingNodeKeys.normalize(released);
        assertEquals('c', released.getKeyChar());
    }

    private static KeyEvent event(int id, int keyCode, int modifiers, char character) {
        return new KeyEvent(new JPanel(), id, 0L, modifiers, keyCode, character);
    }
}
