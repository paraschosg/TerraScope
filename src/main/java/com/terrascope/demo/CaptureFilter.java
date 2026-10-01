package com.terrascope.demo;

import com.terrascope.model.capture.FilterProblem;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * The part of the BPF capture-filter language people type at home: {@code host}, {@code net},
 * {@code port}, {@code portrange} with {@code src} / {@code dst}, {@code ether host}, the protocol
 * names {@code ether arp ip ip6 tcp udp icmp icmp6}, {@code broadcast}, {@code multicast},
 * {@code less} and {@code greater}, combined with {@code and or not && || !} and parentheses. A
 * value after {@code and} / {@code or} repeats the previous primitive ("port 80 or 443"). Host
 * names are looked up in the sample network. Immutable once parsed, thread-safe.
 */
final class CaptureFilter {

    private static final CaptureFilter EVERYTHING = new CaptureFilter("", d -> true);

    private final String text;
    private final Predicate<Dissection> test;

    private CaptureFilter(String text, Predicate<Dissection> test) {
        this.text = text;
        this.test = test;
    }

    static CaptureFilter parse(String expression) throws FilterException {
        String text = expression == null ? "" : expression.trim();
        if (text.isEmpty()) {
            return EVERYTHING;
        }
        Parser parser = new Parser(tokens(text), text.length());
        Predicate<Dissection> test = parser.or();
        if (!parser.atEnd()) {
            Token extra = parser.peek();
            throw new FilterException("\"" + extra.text + "\" is not expected here.", extra.position);
        }
        return new CaptureFilter(text, test);
    }

    String text() {
        return text;
    }

    boolean matches(Dissection d) {
        return test.test(d);
    }

    /** A capture filter that cannot be used. */
    static final class FilterException extends Exception {
        final int position;

        FilterException(String message, int position) {
            super(message);
            this.position = position;
        }

        FilterProblem problem() {
            return new FilterProblem(getMessage(), position);
        }
    }

    private record Token(String text, int position) {
        String lower() {
            return text.toLowerCase(Locale.ROOT);
        }
    }

    private enum Direction { EITHER, SOURCE, DESTINATION }

    private record Qualifiers(String protocol, Direction direction, String type) {
    }

    private static final class Parser {
        private final List<Token> tokens;
        private final int length;
        private int next;
        private Qualifiers last;

        Parser(List<Token> tokens, int length) {
            this.tokens = tokens;
            this.length = length;
        }

        boolean atEnd() {
            return next >= tokens.size();
        }

        Token peek() {
            return tokens.get(next);
        }

        Predicate<Dissection> or() throws FilterException {
            Predicate<Dissection> left = and();
            while (!atEnd() && (peek().lower().equals("or") || peek().text.equals("||"))) {
                Token operator = tokens.get(next++);
                requireMore(operator);
                left = left.or(and());
            }
            return left;
        }

        Predicate<Dissection> and() throws FilterException {
            Predicate<Dissection> left = not();
            while (!atEnd() && (peek().lower().equals("and") || peek().text.equals("&&"))) {
                Token operator = tokens.get(next++);
                requireMore(operator);
                left = left.and(not());
            }
            return left;
        }

        Predicate<Dissection> not() throws FilterException {
            if (!atEnd() && (peek().lower().equals("not") || peek().text.equals("!"))) {
                Token operator = tokens.get(next++);
                requireMore(operator);
                return not().negate();
            }
            return primary();
        }

        Predicate<Dissection> primary() throws FilterException {
            Token token = peek();
            if (token.text.equals("(")) {
                next++;
                requireMore(token);
                Predicate<Dissection> inner = or();
                if (atEnd() || !peek().text.equals(")")) {
                    throw new FilterException("A closing parenthesis is missing.", token.position);
                }
                next++;
                return inner;
            }
            if (token.text.equals(")")) {
                throw new FilterException("There is a closing parenthesis without an opening one.", token.position);
            }
            return primitive();
        }

        private Predicate<Dissection> primitive() throws FilterException {
            Token first = peek();
            String protocol = null;
            Direction direction = Direction.EITHER;
            String type = null;
            String word = first.lower();
            switch (word) {
                case "broadcast" -> {
                    next++;
                    return d -> d.ethernetDestination != null && d.ethernetDestination.equals("ff:ff:ff:ff:ff:ff");
                }
                case "multicast" -> {
                    next++;
                    return d -> d.ethernetDestination != null && !d.ethernetDestination.equals("ff:ff:ff:ff:ff:ff")
                            && (Character.digit(d.ethernetDestination.charAt(1), 16) & 1) == 1;
                }
                case "less", "greater" -> {
                    next++;
                    Token value = value(first, "a length in bytes");
                    int size = number(value, 0, 262_144);
                    return word.equals("less") ? d -> d.originalLength <= size : d -> d.originalLength >= size;
                }
                default -> {
                }
            }
            if (isProtocol(word)) {
                protocol = word;
                next++;
                if (atEnd() || isOperator(peek()) || peek().text.equals(")")) {
                    return protocolTest(protocol, first);
                }
                word = peek().lower();
            }
            if (word.equals("src") || word.equals("dst")) {
                direction = word.equals("src") ? Direction.SOURCE : Direction.DESTINATION;
                Token directionToken = tokens.get(next++);
                requireMore(directionToken);
                word = peek().lower();
                if (word.equals("or") || word.equals("and")) {
                    throw new FilterException("\"src " + word + " dst\" is not supported; write both tests out.",
                            directionToken.position);
                }
            }
            if (word.equals("host") || word.equals("net") || word.equals("port") || word.equals("portrange")) {
                type = word;
                Token typeToken = tokens.get(next++);
                requireMore(typeToken);
            } else if (protocol == null && direction == Direction.EITHER && last != null && looksLikeValue(peek())) {
                return test(last, tokens.get(next++));
            }
            if (atEnd()) {
                throw new FilterException("Something is missing at the end.", length);
            }
            Token value = tokens.get(next++);
            if (type == null) {
                type = value.text.indexOf('/') >= 0 ? "net" : "host";
            }
            last = new Qualifiers(protocol, direction, type);
            return test(last, value);
        }

        private Predicate<Dissection> test(Qualifiers qualifiers, Token value) throws FilterException {
            Direction direction = qualifiers.direction();
            String protocol = qualifiers.protocol();
            return switch (qualifiers.type()) {
                case "port" -> {
                    if (protocol != null && !protocol.equals("tcp") && !protocol.equals("udp")) {
                        throw new FilterException("Ports belong to tcp or udp, not " + protocol + ".", value.position);
                    }
                    int port = number(value, 0, 65_535);
                    yield ports(protocol, direction, port, port);
                }
                case "portrange" -> {
                    int dash = value.text.indexOf('-');
                    if (dash <= 0) {
                        throw new FilterException("Write a port range like 8000-8100.", value.position);
                    }
                    int low = number(new Token(value.text.substring(0, dash), value.position), 0, 65_535);
                    int high = number(new Token(value.text.substring(dash + 1), value.position + dash + 1), 0, 65_535);
                    yield ports(protocol, direction, Math.min(low, high), Math.max(low, high));
                }
                case "net" -> net(direction, value);
                default -> host(protocol, direction, value);
            };
        }

        private Predicate<Dissection> ports(String protocol, Direction direction, int low, int high) {
            return d -> {
                boolean transport = protocol == null ? d.tcp || d.udp : protocol.equals("tcp") ? d.tcp : d.udp;
                if (!transport) {
                    return false;
                }
                boolean source = d.sourcePort >= low && d.sourcePort <= high;
                boolean destination = d.destinationPort >= low && d.destinationPort <= high;
                return switch (direction) {
                    case SOURCE -> source;
                    case DESTINATION -> destination;
                    case EITHER -> source || destination;
                };
            };
        }

        private Predicate<Dissection> net(Direction direction, Token value) throws FilterException {
            String text = value.text;
            int slash = text.indexOf('/');
            String addressText = slash < 0 ? text : text.substring(0, slash);
            long address = Ipv4.tryParse(addressText);
            int prefix = 32;
            if (slash >= 0) {
                String prefixText = text.substring(slash + 1);
                prefix = prefixText.chars().allMatch(Character::isDigit) && !prefixText.isEmpty()
                        && prefixText.length() <= 2 ? Integer.parseInt(prefixText) : -1;
            }
            if (address < 0 || prefix < 0 || prefix > 32) {
                throw new FilterException("\"" + text + "\" is not a network. Write it like 192.168.1.0/24.",
                        value.position);
            }
            long network = Ipv4.network(address, prefix);
            long broadcast = Ipv4.broadcast(address, prefix);
            Predicate<String> inside = candidate -> {
                long parsed = Ipv4.tryParse(candidate);
                return parsed >= network && parsed <= broadcast;
            };
            return addresses(direction, inside, false);
        }

        private Predicate<Dissection> host(String protocol, Direction direction, Token value) throws FilterException {
            if ("ether".equals(protocol)) {
                String mac = Mac.canonical(value.text);
                if (mac == null) {
                    throw new FilterException("\"" + value.text + "\" is not a MAC address.", value.position);
                }
                String lower = Mac.lower(mac);
                return d -> switch (direction) {
                    case SOURCE -> lower.equals(d.ethernetSource);
                    case DESTINATION -> lower.equals(d.ethernetDestination);
                    case EITHER -> lower.equals(d.ethernetSource) || lower.equals(d.ethernetDestination);
                };
            }
            String address = canonicalAddress(value.text);
            if (address == null) {
                if (!looksLikeName(value.text)) {
                    throw new FilterException("\"" + value.text + "\" is not an address or a host name.", value.position);
                }
                address = SampleResolver.lookup(value.text).orElseThrow(() -> new FilterException(
                        "The host name \"" + value.text + "\" is not known.", value.position));
            }
            String wanted = address;
            Predicate<Dissection> base = addresses(direction, wanted::equals, true);
            if (protocol == null || protocol.equals("ip") || protocol.equals("ip6") || protocol.equals("arp")) {
                return protocol == null ? base : protocolTest(protocol, value).and(base);
            }
            return protocolTest(protocol, value).and(base);
        }

        private static Predicate<Dissection> addresses(Direction direction, Predicate<String> test, boolean withArp) {
            return d -> {
                String source = d.networkSource != null ? d.networkSource : withArp ? d.arpSenderAddress : null;
                String destination = d.networkDestination != null ? d.networkDestination
                        : withArp ? d.arpTargetAddress : null;
                boolean fromHere = source != null && test.test(source);
                boolean toHere = destination != null && test.test(destination);
                return switch (direction) {
                    case SOURCE -> fromHere;
                    case DESTINATION -> toHere;
                    case EITHER -> fromHere || toHere;
                };
            };
        }

        private Predicate<Dissection> protocolTest(String protocol, Token where) throws FilterException {
            return switch (protocol) {
                case "ether" -> d -> d.has("eth");
                case "arp" -> d -> d.has("arp");
                case "ip" -> d -> d.ipVersion == 4;
                case "ip6" -> d -> d.ipVersion == 6;
                case "tcp" -> d -> d.tcp;
                case "udp" -> d -> d.udp;
                case "icmp" -> d -> d.has("icmp");
                case "icmp6" -> d -> d.has("icmpv6");
                default -> throw new FilterException("\"" + protocol + "\" is not a protocol the capture filter knows.",
                        where.position);
            };
        }

        private Token value(Token after, String what) throws FilterException {
            if (atEnd()) {
                throw new FilterException("\"" + after.text + "\" needs " + what + " after it.", after.position);
            }
            return tokens.get(next++);
        }

        private void requireMore(Token after) throws FilterException {
            if (atEnd()) {
                throw new FilterException("Something is missing after \"" + after.text + "\".", length);
            }
        }

        private static int number(Token token, int min, int max) throws FilterException {
            String text = token.text;
            if (text.isEmpty() || text.length() > 6 || !text.chars().allMatch(Character::isDigit)) {
                String known = ServiceCatalogNames.portOf(text);
                if (known != null) {
                    return Integer.parseInt(known);
                }
                throw new FilterException("\"" + text + "\" is not a number.", token.position);
            }
            int value = Integer.parseInt(text);
            if (value < min || value > max) {
                throw new FilterException("\"" + text + "\" must be " + min + " to " + max + ".", token.position);
            }
            return value;
        }

        private static boolean isProtocol(String word) {
            return switch (word) {
                case "ether", "arp", "ip", "ip6", "tcp", "udp", "icmp", "icmp6" -> true;
                default -> false;
            };
        }

        private static boolean isOperator(Token token) {
            String lower = token.lower();
            return lower.equals("and") || lower.equals("or") || token.text.equals("&&") || token.text.equals("||");
        }

        private static boolean looksLikeValue(Token token) {
            char first = token.text.charAt(0);
            return Character.isDigit(first) || token.text.indexOf(':') >= 0;
        }
    }

    /** Service names the capture filter accepts instead of port numbers ("port https"). */
    private static final class ServiceCatalogNames {
        static String portOf(String name) {
            return switch (name.toLowerCase(Locale.ROOT)) {
                case "http", "www" -> "80";
                case "https" -> "443";
                case "ssh" -> "22";
                case "telnet" -> "23";
                case "domain", "dns" -> "53";
                case "ftp" -> "21";
                case "smtp" -> "25";
                case "ntp" -> "123";
                case "mdns" -> "5353";
                default -> null;
            };
        }
    }

    private static String canonicalAddress(String text) {
        if (Ipv4.isAddress(text)) {
            return text;
        }
        return Ipv6.canonical(text);
    }

    private static boolean looksLikeName(String text) {
        return !text.isEmpty() && text.chars().allMatch(c -> Character.isLetterOrDigit(c) || c == '.' || c == '-' || c == '_');
    }

    private static List<Token> tokens(String text) throws FilterException {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
            } else if (c == '(' || c == ')') {
                tokens.add(new Token(String.valueOf(c), i++));
            } else if ((c == '&' || c == '|') && i + 1 < text.length() && text.charAt(i + 1) == c) {
                tokens.add(new Token(text.substring(i, i + 2), i));
                i += 2;
            } else if (c == '!') {
                tokens.add(new Token("!", i++));
            } else if (c == '&' || c == '|' || c == '=' || c == '<' || c == '>' || c == '"') {
                throw new FilterException("\"" + c + "\" does not belong in a capture filter. Capture filters read like "
                        + "\"tcp port 443\" or \"host 192.168.1.10\".", i);
            } else {
                int start = i;
                while (i < text.length() && !Character.isWhitespace(text.charAt(i)) && "()!&|".indexOf(text.charAt(i)) < 0) {
                    i++;
                }
                tokens.add(new Token(text.substring(start, i), start));
            }
        }
        return tokens;
    }
}
