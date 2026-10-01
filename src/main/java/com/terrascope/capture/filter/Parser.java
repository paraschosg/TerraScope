package com.terrascope.capture.filter;

import com.terrascope.capture.dissect.Address;
import com.terrascope.capture.dissect.AddressKind;
import com.terrascope.capture.dissect.FieldKey;
import com.terrascope.capture.dissect.FieldType;
import com.terrascope.capture.filter.Condition.Operator;
import com.terrascope.capture.filter.Token.Type;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Optional;

/**
 * Recursive-descent parser of the display filter grammar:
 * <pre>
 *   filter     = [ or ]
 *   or         = and { ("||" | "or") and }
 *   and        = unary { ("&amp;&amp;" | "and") unary }
 *   unary      = ("!" | "not") unary | "(" or ")" | test
 *   test       = protocol | "problem" | field [ operator value ]
 *   operator   = "==" | "!=" | "&lt;" | "&lt;=" | "&gt;" | "&gt;=" | "contains"
 * </pre>
 * Lists of {@code &&} and {@code ||} are parsed in a loop, so thousands of terms are fine; nesting
 * by parentheses and negation is limited to {@value #DEEPEST} levels.
 */
final class Parser {

    static final int DEEPEST = 64;

    private final List<Token> tokens;
    private int next;
    private int depth;

    private Parser(List<Token> tokens) {
        this.tokens = tokens;
    }

    /** The condition of a non-blank filter. */
    static Condition parse(String text) throws FilterSyntaxException {
        Parser parser = new Parser(Lexer.tokens(text));
        Condition condition = parser.or();
        Token rest = parser.peek();
        if (rest.is(Type.CLOSE)) {
            throw new FilterSyntaxException("This ) has no matching (", rest.position());
        }
        if (!rest.is(Type.END)) {
            throw new FilterSyntaxException("Expected && or || before " + rest.shown(), rest.position());
        }
        return condition;
    }

    private Token peek() {
        return tokens.get(next);
    }

    private Token take() {
        Token token = tokens.get(next);
        if (!token.is(Type.END)) {
            next++;
        }
        return token;
    }

    private Condition or() throws FilterSyntaxException {
        List<Condition> alternatives = new ArrayList<>();
        alternatives.add(and());
        while (peek().is(Type.OR)) {
            take();
            alternatives.add(and());
        }
        return alternatives.size() == 1 ? alternatives.getFirst() : new Condition.AnyOf(List.copyOf(alternatives));
    }

    private Condition and() throws FilterSyntaxException {
        List<Condition> parts = new ArrayList<>();
        parts.add(unary());
        while (peek().is(Type.AND)) {
            take();
            parts.add(unary());
        }
        return parts.size() == 1 ? parts.getFirst() : new Condition.AllOf(List.copyOf(parts));
    }

    private Condition unary() throws FilterSyntaxException {
        Token token = take();
        switch (token.type()) {
            case NOT -> {
                enter(token);
                Condition negated = new Condition.Not(unary());
                depth--;
                return negated;
            }
            case OPEN -> {
                enter(token);
                Condition inner = or();
                Token close = take();
                if (!close.is(Type.CLOSE)) {
                    throw new FilterSyntaxException(close.is(Type.END)
                            ? "A closing parenthesis is missing for this ("
                            : "Expected && or || before " + close.shown(),
                            close.is(Type.END) ? token.position() : close.position());
                }
                depth--;
                return inner;
            }
            case WORD -> {
                return test(token);
            }
            case END -> throw new FilterSyntaxException("Expected a field or protocol at the end", token.position());
            default -> throw new FilterSyntaxException("Expected a field or protocol, not " + token.shown(),
                    token.position());
        }
    }

    private void enter(Token token) throws FilterSyntaxException {
        if (++depth > DEEPEST) {
            throw new FilterSyntaxException("The filter is nested too deeply", token.position());
        }
    }

    private Condition test(Token word) throws FilterSyntaxException {
        String name = word.text().toLowerCase(Locale.ROOT);
        Optional<FieldKey> field = FieldKey.named(name);
        if (field.isPresent()) {
            return field(field.get(), word);
        }
        Optional<Integer> protocol = Vocabulary.protocol(name);
        if (protocol.isPresent() || name.equals(Vocabulary.PROBLEM)) {
            if (peek().comparison()) {
                throw new FilterSyntaxException("\"" + word.text() + "\" cannot be compared; compare one of "
                        + "its fields, e.g. tcp.port == 443", peek().position());
            }
            return protocol.isPresent()
                    ? new Condition.HasLayer(protocol.get())
                    : new Condition.HasProblem(Vocabulary.problemNotes());
        }
        if (looksLikeValue(name)) {
            throw new FilterSyntaxException("A value needs a field in front of it, e.g. ip.addr == " + word.text(),
                    word.position());
        }
        throw new FilterSyntaxException("Unknown field or protocol \"" + word.text() + "\"", word.position());
    }

    private static boolean looksLikeValue(String word) {
        return Character.isDigit(word.charAt(0)) || Address.parse(word.split("/", 2)[0]).isPresent();
    }

    private Condition field(FieldKey key, Token word) throws FilterSyntaxException {
        long keyBits = Condition.keyBits(key);
        boolean decoded = Vocabulary.decodedLayers(key) != 0;
        if (!peek().comparison()) {
            return new Condition.Present(key, keyBits, decoded);
        }
        Token operatorToken = take();
        Operator operator = operator(operatorToken);
        checkOperator(key, operator, operatorToken);
        Token value = take();
        if (!value.is(Type.WORD) && !value.is(Type.STRING)) {
            throw new FilterSyntaxException("A value is missing after " + operatorToken.text(), value.position());
        }
        return switch (key.type()) {
            case NUMBER -> new Condition.NumberTest(key, keyBits, operator, number(key, value), decoded);
            case FLAG -> new Condition.NumberTest(key, keyBits, operator, flag(key, value), decoded);
            case IPV4, IPV6, MAC -> address(key, keyBits, operator == Operator.EQUAL, value, decoded);
            case TEXT -> new Condition.TextTest(key, keyBits, operator, value.text(), decoded);
        };
    }

    private static Operator operator(Token token) {
        return switch (token.type()) {
            case EQUAL -> Operator.EQUAL;
            case NOT_EQUAL -> Operator.NOT_EQUAL;
            case LESS -> Operator.LESS;
            case LESS_EQUAL -> Operator.LESS_EQUAL;
            case GREATER -> Operator.GREATER;
            case GREATER_EQUAL -> Operator.GREATER_EQUAL;
            default -> Operator.CONTAINS;
        };
    }

    private static void checkOperator(FieldKey key, Operator operator, Token token) throws FilterSyntaxException {
        boolean equality = operator == Operator.EQUAL || operator == Operator.NOT_EQUAL;
        boolean fits = switch (key.type()) {
            case NUMBER -> operator != Operator.CONTAINS;
            case TEXT -> equality || operator == Operator.CONTAINS;
            case FLAG, IPV4, IPV6, MAC -> equality;
        };
        if (!fits) {
            String allowed = switch (key.type()) {
                case NUMBER -> "==, !=, <, <=, > or >=";
                case TEXT -> "==, != or contains";
                default -> "== or !=";
            };
            throw new FilterSyntaxException(key.fieldName() + " can only be compared with " + allowed,
                    token.position());
        }
    }

    private static long number(FieldKey key, Token value) throws FilterSyntaxException {
        String text = value.text().toLowerCase(Locale.ROOT);
        boolean hex = text.startsWith("0x") && text.length() > 2;
        String digits = hex ? text.substring(2) : text;
        if (digits.isEmpty() || digits.length() > (hex ? 12 : 15)) {
            throw needs(key, value);
        }
        long result = 0;
        for (int i = 0; i < digits.length(); i++) {
            int digit = Character.digit(digits.charAt(i), hex ? 16 : 10);
            if (digit < 0) {
                throw needs(key, value);
            }
            result = result * (hex ? 16 : 10) + digit;
        }
        return result;
    }

    private static long flag(FieldKey key, Token value) throws FilterSyntaxException {
        return switch (value.text().toLowerCase(Locale.ROOT)) {
            case "1", "true" -> 1;
            case "0", "false" -> 0;
            default -> throw needs(key, value);
        };
    }

    private static Condition address(FieldKey key, long keyBits, boolean equal, Token value, boolean decoded)
            throws FilterSyntaxException {
        AddressKind kind = Vocabulary.addressKind(key);
        String text = value.text().trim();
        int slash = text.indexOf('/');
        String addressText = slash < 0 ? text : text.substring(0, slash);
        Optional<Address> parsed = switch (kind) {
            case IPV4 -> Address.parseIpv4(addressText);
            case IPV6 -> Address.parseIpv6(addressText);
            default -> Address.parseMac(addressText);
        };
        if (parsed.isEmpty()) {
            Optional<Address> other = Address.parse(addressText);
            if (other.isPresent() && other.get().kind() == AddressKind.IPV6 && kind == AddressKind.IPV4) {
                throw new FilterSyntaxException(key.fieldName() + " is for IPv4; use ipv6." + suffix(key)
                        + " for IPv6 addresses", value.position());
            }
            if (other.isPresent() && other.get().kind() == AddressKind.IPV4 && kind == AddressKind.IPV6) {
                throw new FilterSyntaxException(key.fieldName() + " is for IPv6; use ip." + suffix(key)
                        + " for IPv4 addresses", value.position());
            }
            throw needs(key, value);
        }
        Address address = parsed.get();
        int bits = address.bits();
        int prefix = bits;
        if (slash >= 0) {
            if (kind == AddressKind.MAC) {
                throw needs(key, value);
            }
            String prefixText = text.substring(slash + 1);
            prefix = prefixText.isEmpty() || prefixText.length() > 3 || !prefixText.chars().allMatch(Character::isDigit)
                    ? -1 : Integer.parseInt(prefixText);
            if (prefix < 0 || prefix > bits) {
                throw new FilterSyntaxException("The network size after / must be 0 to " + bits,
                        value.position() + slash + 1);
            }
        }
        long highMask;
        long lowMask;
        if (kind == AddressKind.IPV6) {
            highMask = prefix >= 64 ? -1L : prefix == 0 ? 0 : -1L << (64 - prefix);
            lowMask = prefix <= 64 ? 0 : prefix == 128 ? -1L : -1L << (128 - prefix);
        } else {
            highMask = 0;
            lowMask = prefix == 0 ? 0 : ((1L << bits) - 1) & (-1L << (bits - prefix));
        }
        return new Condition.AddressTest(key, keyBits, equal, address.high() & highMask, address.low() & lowMask,
                highMask, lowMask, decoded);
    }

    private static String suffix(FieldKey key) {
        return key.fieldName().substring(key.fieldName().indexOf('.') + 1);
    }

    private static FilterSyntaxException needs(FieldKey key, Token value) {
        String what = switch (key.type()) {
            case IPV4 -> "an IPv4 address or network such as 192.168.1.0/24";
            case IPV6 -> "an IPv6 address or network such as fe80::/10";
            default -> key.type().phrase();
        };
        return new FilterSyntaxException(key.fieldName() + " needs " + what + ", not " + value.shown(),
                value.position());
    }
}
