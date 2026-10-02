package com.terrascope.data;

/**
 * A search text as the pattern of {@code LIKE ? ESCAPE '\'}: matches rows that contain the text,
 * ignoring the case of ASCII letters. Percent signs and underscores in the text mean themselves.
 */
final class SearchPattern {

    private SearchPattern() {
    }

    /** True when the query asks for everything. */
    static boolean matchesAll(String query) {
        return query == null || query.isBlank();
    }

    static String containing(String query) {
        String text = query.strip();
        StringBuilder pattern = new StringBuilder(text.length() + 8).append('%');
        for (int i = 0; i < text.length(); i++) {
            char c = text.charAt(i);
            if (c == '%' || c == '_' || c == '\\') {
                pattern.append('\\');
            }
            pattern.append(c);
        }
        return pattern.append('%').toString();
    }
}
