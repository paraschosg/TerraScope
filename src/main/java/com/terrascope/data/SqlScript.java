package com.terrascope.data;

import java.util.ArrayList;
import java.util.List;

/**
 * Splits a migration script into statements at the semicolons that are not inside a string, a
 * quoted name or a comment. Comments are removed. Statements that contain semicolons themselves
 * (triggers) are not supported.
 */
final class SqlScript {

    private SqlScript() {
    }

    static List<String> statements(String script) {
        List<String> statements = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int length = script.length();
        int index = 0;
        while (index < length) {
            char c = script.charAt(index);
            if (c == '-' && index + 1 < length && script.charAt(index + 1) == '-') {
                index = endOfLine(script, index);
            } else if (c == '/' && index + 1 < length && script.charAt(index + 1) == '*') {
                int end = script.indexOf("*/", index + 2);
                index = end < 0 ? length : end + 2;
                current.append(' ');
            } else if (c == '\'' || c == '"') {
                int end = endOfQuoted(script, index, c);
                current.append(script, index, end);
                index = end;
            } else if (c == ';') {
                add(statements, current);
                index++;
            } else {
                current.append(c);
                index++;
            }
        }
        add(statements, current);
        return statements;
    }

    private static int endOfLine(String script, int from) {
        int end = script.indexOf('\n', from);
        return end < 0 ? script.length() : end;
    }

    /** Index after the closing quote; a doubled quote inside is part of the text. */
    private static int endOfQuoted(String script, int start, char quote) {
        int index = start + 1;
        while (index < script.length()) {
            if (script.charAt(index) == quote) {
                if (index + 1 < script.length() && script.charAt(index + 1) == quote) {
                    index += 2;
                    continue;
                }
                return index + 1;
            }
            index++;
        }
        return script.length();
    }

    private static void add(List<String> statements, StringBuilder current) {
        String statement = current.toString().strip();
        if (!statement.isEmpty()) {
            statements.add(statement);
        }
        current.setLength(0);
    }
}
