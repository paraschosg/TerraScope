package com.terrascope.capture.filter;

import com.terrascope.capture.filter.Token.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;

/**
 * Splits display filter text into tokens. Words are runs of ASCII letters, digits and the
 * characters {@code . _ - : /}, which covers field names, numbers and addresses including
 * networks; text with other characters goes in double quotes, where {@code \"} and {@code \\}
 * escape. The words {@code and}, {@code or}, {@code not}, {@code contains} and the comparison
 * words {@code eq ne lt le gt ge} are accepted as spellings of the symbols.
 */
final class Lexer {

    private final String text;
    private int position;

    private Lexer(String text) {
        this.text = text;
    }

    static List<Token> tokens(String text) throws FilterSyntaxException {
        return new Lexer(text).all();
    }

    private List<Token> all() throws FilterSyntaxException {
        List<Token> tokens = new ArrayList<>();
        while (true) {
            while (position < text.length() && Character.isWhitespace(text.charAt(position))) {
                position++;
            }
            if (position == text.length()) {
                tokens.add(new Token(Type.END, "", position));
                return tokens;
            }
            tokens.add(next());
        }
    }

    private Token next() throws FilterSyntaxException {
        int start = position;
        char c = text.charAt(position);
        if (c == '"') {
            return string(start);
        }
        if (wordCharacter(c)) {
            while (position < text.length() && wordCharacter(text.charAt(position))) {
                position++;
            }
            return word(text.substring(start, position), start);
        }
        char following = position + 1 < text.length() ? text.charAt(position + 1) : 0;
        position++;
        return switch (c) {
            case '(' -> new Token(Type.OPEN, "(", start);
            case ')' -> new Token(Type.CLOSE, ")", start);
            case '!' -> {
                if (following == '=') {
                    position++;
                    yield new Token(Type.NOT_EQUAL, "!=", start);
                }
                yield new Token(Type.NOT, "!", start);
            }
            case '=' -> {
                if (following != '=') {
                    throw new FilterSyntaxException("Use == to compare", start);
                }
                position++;
                yield new Token(Type.EQUAL, "==", start);
            }
            case '<', '>' -> {
                boolean orEqual = following == '=';
                if (orEqual) {
                    position++;
                }
                Type type = c == '<' ? orEqual ? Type.LESS_EQUAL : Type.LESS
                        : orEqual ? Type.GREATER_EQUAL : Type.GREATER;
                yield new Token(type, text.substring(start, position), start);
            }
            case '&', '|' -> {
                if (following != c) {
                    throw new FilterSyntaxException("Use " + c + c + " to combine conditions", start);
                }
                position++;
                yield new Token(c == '&' ? Type.AND : Type.OR, text.substring(start, position), start);
            }
            default -> throw new FilterSyntaxException("The character '" + printable(start)
                    + "' cannot be used here; put text in double quotes", start);
        };
    }

    private String printable(int at) {
        int point = text.codePointAt(at);
        return Character.isISOControl(point) ? String.format("U+%04X", point) : Character.toString(point);
    }

    private Token string(int start) throws FilterSyntaxException {
        StringBuilder value = new StringBuilder();
        position++;
        while (position < text.length()) {
            char c = text.charAt(position++);
            if (c == '"') {
                return new Token(Type.STRING, value.toString(), start);
            }
            if (c == '\\') {
                if (position == text.length()) {
                    break;
                }
                char escaped = text.charAt(position++);
                if (escaped != '"' && escaped != '\\') {
                    throw new FilterSyntaxException("Only \\\" and \\\\ can be escaped in quoted text",
                            position - 2);
                }
                value.append(escaped);
            } else {
                value.append(c);
            }
        }
        throw new FilterSyntaxException("The quoted text is not closed with \"", start);
    }

    private static Token word(String word, int start) {
        Type type = switch (word.toLowerCase(Locale.ROOT)) {
            case "and" -> Type.AND;
            case "or" -> Type.OR;
            case "not" -> Type.NOT;
            case "contains" -> Type.CONTAINS;
            case "eq" -> Type.EQUAL;
            case "ne" -> Type.NOT_EQUAL;
            case "lt" -> Type.LESS;
            case "le" -> Type.LESS_EQUAL;
            case "gt" -> Type.GREATER;
            case "ge" -> Type.GREATER_EQUAL;
            default -> Type.WORD;
        };
        return new Token(type, word, start);
    }

    private static boolean wordCharacter(char c) {
        return c >= 'a' && c <= 'z' || c >= 'A' && c <= 'Z' || c >= '0' && c <= '9'
                || c == '.' || c == '_' || c == '-' || c == ':' || c == '/';
    }
}
