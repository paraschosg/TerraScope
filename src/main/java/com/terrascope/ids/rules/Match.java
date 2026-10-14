package com.terrascope.ids.rules;

import java.util.regex.Pattern;

/** One payload test of a rule, in rule order: a content, a pcre or an isdataat. */
public sealed interface Match {

    Buffer buffer();

    /**
     * {@code content}: bytes to find. Positions follow Suricata: {@code offset}/{@code depth} are
     * absolute in the buffer; {@code distance}/{@code within} count from the end of the previous
     * match in the same buffer. -1 means not set.
     */
    record Content(byte[] pattern, boolean nocase, boolean negated, Buffer buffer, int offset, int depth, int distance,
                   int within, boolean startsWith, boolean endsWith, boolean fastPattern) implements Match {

        public boolean relative() {
            return distance >= 0 || within >= 0;
        }

        public Content withBuffer(Buffer b) {
            return new Content(pattern, nocase, negated, b, offset, depth, distance, within, startsWith, endsWith, fastPattern);
        }
    }

    /** {@code pcre}: a regular expression over the buffer read as ISO-8859-1 (one char per byte). */
    record Pcre(Pattern pattern, boolean negated, boolean relative, Buffer buffer) implements Match {
    }

    /** {@code isdataat}: whether the buffer has a byte at {@code position} (from the previous match when relative). */
    record IsDataAt(int position, boolean negated, boolean relative, Buffer buffer) implements Match {
    }
}
