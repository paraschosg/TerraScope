package com.terrascope.capture.filter;

import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldValues;

import java.util.List;
import java.util.Locale;

/**
 * A compiled display filter expression. A comparison with a field the packet does not have is
 * false, whatever the operator; {@code !=} is true when the packet has the field and none of its
 * values equals the one given, so that {@code ip.addr != 10.0.0.1} hides every packet from and
 * to that address.
 */
sealed interface Condition {

    boolean test(FilterSubject packet);

    /** True when evaluating needs values that are only known after decoding the packet. */
    boolean decodes();

    /** A key and the keys it stands for, as one bit per {@link FieldKey} ordinal. */
    static long keyBits(FieldKey key) {
        long bits = 1L << key.ordinal();
        for (FieldKey part : key.parts()) {
            bits |= 1L << part.ordinal();
        }
        return bits;
    }

    record AnyOf(List<Condition> alternatives) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            for (Condition alternative : alternatives) {
                if (alternative.test(packet)) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean decodes() {
            return alternatives.stream().anyMatch(Condition::decodes);
        }
    }

    record AllOf(List<Condition> parts) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            for (Condition part : parts) {
                if (!part.test(packet)) {
                    return false;
                }
            }
            return true;
        }

        @Override
        public boolean decodes() {
            return parts.stream().anyMatch(Condition::decodes);
        }
    }

    record Not(Condition negated) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            return !negated.test(packet);
        }

        @Override
        public boolean decodes() {
            return negated.decodes();
        }
    }

    /** A protocol name: one of its layers is present. */
    record HasLayer(int layerBits) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            return (packet.layerMask() & layerBits) != 0;
        }

        @Override
        public boolean decodes() {
            return false;
        }
    }

    /** The word "problem": the packet carries a note that marks a problem. */
    record HasProblem(int noteBits) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            return (packet.notes() & noteBits) != 0;
        }

        @Override
        public boolean decodes() {
            return false;
        }
    }

    /** A field on its own: the packet has it. */
    record Present(FieldKey key, long keyBits, boolean decoded) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            FieldValues values = packet.values(key);
            for (int i = 0; i < values.count(); i++) {
                if ((keyBits & 1L << values.key(i).ordinal()) != 0) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean decodes() {
            return decoded;
        }
    }

    /** A number or flag compared with one of the six operators. */
    record NumberTest(FieldKey key, long keyBits, Operator operator, long value, boolean decoded)
            implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            FieldValues values = packet.values(key);
            boolean present = false;
            for (int i = 0; i < values.count(); i++) {
                if ((keyBits & 1L << values.key(i).ordinal()) == 0) {
                    continue;
                }
                present = true;
                long actual = values.low(i);
                boolean holds = switch (operator) {
                    case EQUAL, NOT_EQUAL -> actual == value;
                    case LESS -> actual < value;
                    case LESS_EQUAL -> actual <= value;
                    case GREATER -> actual > value;
                    case GREATER_EQUAL -> actual >= value;
                    case CONTAINS -> false;
                };
                if (holds) {
                    return operator != Operator.NOT_EQUAL;
                }
            }
            return present && operator == Operator.NOT_EQUAL;
        }

        @Override
        public boolean decodes() {
            return decoded;
        }
    }

    /** An address compared with an address or a network: the first {@code prefix} bits decide. */
    record AddressTest(FieldKey key, long keyBits, boolean equal, long high, long low, long highMask,
                       long lowMask, boolean decoded) implements Condition {
        @Override
        public boolean test(FilterSubject packet) {
            FieldValues values = packet.values(key);
            boolean present = false;
            for (int i = 0; i < values.count(); i++) {
                if ((keyBits & 1L << values.key(i).ordinal()) == 0) {
                    continue;
                }
                present = true;
                if ((values.high(i) & highMask) == high && (values.low(i) & lowMask) == low) {
                    return equal;
                }
            }
            return present && !equal;
        }

        @Override
        public boolean decodes() {
            return decoded;
        }
    }

    /** Text compared without regard to case. */
    record TextTest(FieldKey key, long keyBits, Operator operator, String value, boolean decoded)
            implements Condition {

        public TextTest {
            value = value.toLowerCase(Locale.ROOT);
        }

        @Override
        public boolean test(FilterSubject packet) {
            FieldValues values = packet.values(key);
            boolean present = false;
            for (int i = 0; i < values.count(); i++) {
                if ((keyBits & 1L << values.key(i).ordinal()) == 0 || values.text(i) == null) {
                    continue;
                }
                present = true;
                String actual = values.text(i);
                boolean holds = operator == Operator.CONTAINS
                        ? containsIgnoringCase(actual, value)
                        : actual.equalsIgnoreCase(value);
                if (holds) {
                    return operator != Operator.NOT_EQUAL;
                }
            }
            return present && operator == Operator.NOT_EQUAL;
        }

        private static boolean containsIgnoringCase(String text, String part) {
            int last = text.length() - part.length();
            for (int start = 0; start <= last; start++) {
                if (text.regionMatches(true, start, part, 0, part.length())) {
                    return true;
                }
            }
            return false;
        }

        @Override
        public boolean decodes() {
            return decoded;
        }
    }

    enum Operator {
        EQUAL("=="), NOT_EQUAL("!="), LESS("<"), LESS_EQUAL("<="), GREATER(">"), GREATER_EQUAL(">="),
        CONTAINS("contains");

        private final String symbol;

        Operator(String symbol) {
            this.symbol = symbol;
        }

        String symbol() {
            return symbol;
        }
    }
}
