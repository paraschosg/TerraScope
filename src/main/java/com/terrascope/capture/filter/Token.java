package com.terrascope.capture.filter;

/**
 * A piece of display filter text.
 *
 * @param text     the word, or the content of a quoted string with its escapes resolved
 * @param position 0-based position of the first character in the filter text
 */
record Token(Type type, String text, int position) {

    enum Type {
        WORD, STRING, OPEN, CLOSE, NOT, AND, OR, EQUAL, NOT_EQUAL, LESS, LESS_EQUAL, GREATER, GREATER_EQUAL,
        CONTAINS, END
    }

    boolean is(Type wanted) {
        return type == wanted;
    }

    boolean comparison() {
        return switch (type) {
            case EQUAL, NOT_EQUAL, LESS, LESS_EQUAL, GREATER, GREATER_EQUAL, CONTAINS -> true;
            default -> false;
        };
    }

    /** How the token reads in a message, e.g. "==" or "\"tcp\"". */
    String shown() {
        return switch (type) {
            case WORD -> "\"" + text + "\"";
            case STRING -> "a quoted text";
            case END -> "the end";
            default -> text;
        };
    }
}
