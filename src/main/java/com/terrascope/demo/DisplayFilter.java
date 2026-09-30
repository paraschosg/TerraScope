package com.terrascope.demo;

import com.terrascope.demo.FilterFields.Entry;
import com.terrascope.demo.FilterFields.Type;
import com.terrascope.model.capture.FilterProblem;
import com.terrascope.model.capture.PacketField;
import com.terrascope.model.capture.PacketLayer;
import com.terrascope.model.capture.PacketNote;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.function.Predicate;

/**
 * A parsed display filter, in the syntax {@code CaptureService.checkDisplayFilter} documents:
 * protocol names, {@code field == value} with {@code == != < <= > >= contains}, combined with
 * {@code && || !} (or {@code and or not}) and parentheses. A field with several values (ip.addr)
 * matches {@code ==} when any value does; {@code !=} is its exact opposite. Text compares ignore
 * case. A flag field written alone means "is set". Immutable, thread-safe.
 */
final class DisplayFilter {

    /** What a filter looks at: one packet. */
    interface Subject {
        /** The quick reading of the packet. */
        Dissection facts();

        /** 1-based. */
        int number();

        /** Bit set of {@link PacketNote} ordinals. */
        int notes();

        /** The packet's conversation, or null. */
        StreamContext stream();

        /** The decoded layers; built on first use. */
        List<PacketLayer> layers();
    }

    private static final DisplayFilter EVERYTHING = new DisplayFilter("", subject -> true);

    private final String text;
    private final Predicate<Subject> test;

    private DisplayFilter(String text, Predicate<Subject> test) {
        this.text = text;
        this.test = test;
    }

    static DisplayFilter parse(String expression) throws FilterException {
        String text = expression == null ? "" : expression.trim();
        if (text.isEmpty()) {
            return EVERYTHING;
        }
        Parser parser = new Parser(text, tokens(text));
        Predicate<Subject> test = parser.or();
        if (!parser.atEnd()) {
            Token extra = parser.peek();
            throw new FilterException(extra.text.equals(")")
                    ? "There is a closing parenthesis without an opening one."
                    : "\"" + extra.text + "\" is not expected here. Join tests with && or ||.", extra.position);
        }
        return new DisplayFilter(text, test);
    }

    String text() {
        return text;
    }

    boolean everything() {
        return text.isEmpty();
    }

    boolean matches(Subject subject) {
        return test.test(subject);
    }

    /** A display filter that cannot be used. */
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

    // Parsing ----------------------------------------------------------------------------------

    private enum Kind { WORD, STRING, OPERATOR, AND, OR, NOT, OPEN, CLOSE }

    private record Token(Kind kind, String text, int position) {
    }

    private enum Comparison { EQ, NE, LT, LE, GT, GE, CONTAINS }

    private static final class Parser {
        private final String source;
        private final List<Token> tokens;
        private int next;

        Parser(String source, List<Token> tokens) {
            this.source = source;
            this.tokens = tokens;
        }

        boolean atEnd() {
            return next >= tokens.size();
        }

        Token peek() {
            return tokens.get(next);
        }

        Predicate<Subject> or() throws FilterException {
            Predicate<Subject> left = and();
            while (!atEnd() && peek().kind() == Kind.OR) {
                expectMore(tokens.get(next++));
                left = left.or(and());
            }
            return left;
        }

        Predicate<Subject> and() throws FilterException {
            Predicate<Subject> left = unary();
            while (!atEnd() && peek().kind() == Kind.AND) {
                expectMore(tokens.get(next++));
                left = left.and(unary());
            }
            return left;
        }

        Predicate<Subject> unary() throws FilterException {
            Token token = peek();
            switch (token.kind()) {
                case NOT -> {
                    next++;
                    expectMore(token);
                    return unary().negate();
                }
                case OPEN -> {
                    next++;
                    expectMore(token);
                    Predicate<Subject> inner = or();
                    if (atEnd() || peek().kind() != Kind.CLOSE) {
                        throw new FilterException("A closing parenthesis is missing.", token.position());
                    }
                    next++;
                    return inner;
                }
                case WORD -> {
                    next++;
                    return test(token);
                }
                case CLOSE -> throw new FilterException("There is a closing parenthesis without an opening one.",
                        token.position());
                default -> throw new FilterException("\"" + token.text() + "\" cannot start a test. Start with a "
                        + "protocol like tcp or a field like ip.addr.", token.position());
            }
        }

        private Predicate<Subject> test(Token name) throws FilterException {
            String field = name.text().toLowerCase(Locale.ROOT);
            boolean compared = !atEnd() && peek().kind() == Kind.OPERATOR;
            if (FilterFields.PROTOCOLS.contains(field) && FilterFields.find(field) == null) {
                if (compared) {
                    throw new FilterException("\"" + name.text() + "\" is a protocol. Compare one of its fields, "
                            + "for example " + field + ".port == 443.", peek().position());
                }
                String key = switch (field) {
                    case "bootp" -> "dhcp";
                    case "ssl" -> "tls";
                    default -> field;
                };
                return key.equals("frame") ? subject -> true : subject -> subject.facts().has(key);
            }
            Entry entry = FilterFields.find(field);
            if (entry == null) {
                throw new FilterException("\"" + name.text() + "\" is not a field or protocol the filter knows.",
                        name.position());
            }
            if (!compared) {
                if (entry.type() == Type.FLAG) {
                    return subject -> values(entry.name(), subject).stream().anyMatch(value -> !value.equals("0"));
                }
                return subject -> !values(entry.name(), subject).isEmpty();
            }
            Token operator = tokens.get(next++);
            if (atEnd()) {
                throw new FilterException("A value is missing after \"" + operator.text() + "\".", operator.position());
            }
            Token value = tokens.get(next++);
            if (value.kind() != Kind.WORD && value.kind() != Kind.STRING) {
                throw new FilterException("A value is missing after \"" + operator.text() + "\".", value.position());
            }
            Comparison comparison = comparison(operator.text());
            Predicate<String> accepts = accepts(entry, comparison, value);
            if (comparison == Comparison.NE) {
                return subject -> values(entry.name(), subject).stream().noneMatch(accepts);
            }
            return subject -> values(entry.name(), subject).stream().anyMatch(accepts);
        }

        /** The test for one value; for != it is the equality test, which the caller negates. */
        private Predicate<String> accepts(Entry entry, Comparison operator, Token token) throws FilterException {
            Comparison comparison = operator == Comparison.NE ? Comparison.EQ : operator;
            String literal = token.text();
            if (comparison == Comparison.CONTAINS) {
                String wanted = literal.toLowerCase(Locale.ROOT);
                return value -> value.toLowerCase(Locale.ROOT).contains(wanted);
            }
            Type type = entry.type();
            boolean ordering = comparison != Comparison.EQ && comparison != Comparison.NE;
            Long number = token.kind() == Kind.WORD ? number(literal) : null;
            if (type == Type.NUMBER || type == Type.FLAG) {
                if (number == null) {
                    throw new FilterException(entry.name() + " holds a number; \"" + literal + "\" is not one.",
                            token.position());
                }
                return value -> {
                    Long actual = number(value);
                    return actual != null && holds(comparison, Long.compare(actual, number));
                };
            }
            if (ordering && number == null) {
                throw new FilterException("\"" + token.text() + "\" cannot be compared with <, <=, > or >=. "
                        + "Use == or contains.", token.position());
            }
            if (type == Type.ADDRESS) {
                return addressTest(literal, token, entry.name());
            }
            if (type == Type.MAC) {
                String mac = Mac.canonical(literal);
                if (mac == null) {
                    throw new FilterException("\"" + literal + "\" is not a MAC address like dc:39:6f:2a:b1:40.",
                            token.position());
                }
                return value -> mac.equalsIgnoreCase(value);
            }
            return value -> {
                if (number != null) {
                    Long actual = number(value);
                    if (actual != null) {
                        return holds(comparison, Long.compare(actual, number));
                    }
                }
                return value.equalsIgnoreCase(literal);
            };
        }

        private Predicate<String> addressTest(String literal, Token token, String field) throws FilterException {
            int slash = literal.indexOf('/');
            if (slash > 0 && Ipv4.isAddress(literal.substring(0, slash))) {
                String prefixText = literal.substring(slash + 1);
                int prefix = prefixText.matches("\\d{1,2}") ? Integer.parseInt(prefixText) : -1;
                if (prefix < 0 || prefix > 32) {
                    throw new FilterException("\"" + literal + "\" is not a network like 192.168.1.0/24.",
                            token.position());
                }
                long base = Ipv4.parse(literal.substring(0, slash));
                long network = Ipv4.network(base, prefix);
                long broadcast = Ipv4.broadcast(base, prefix);
                return value -> {
                    long parsed = Ipv4.tryParse(value);
                    return parsed >= network && parsed <= broadcast;
                };
            }
            if (Ipv4.isAddress(literal)) {
                return literal::equals;
            }
            String ipv6 = Ipv6.canonical(literal);
            if (ipv6 != null) {
                return ipv6::equals;
            }
            String resolved = SampleResolver.lookup(literal).orElse(null);
            if (resolved != null) {
                return resolved::equals;
            }
            throw new FilterException(field + " holds an address; \"" + literal + "\" is not one.", token.position());
        }

        private Comparison comparison(String operator) {
            return switch (operator) {
                case "==", "eq" -> Comparison.EQ;
                case "!=", "ne" -> Comparison.NE;
                case "<", "lt" -> Comparison.LT;
                case "<=", "le" -> Comparison.LE;
                case ">", "gt" -> Comparison.GT;
                case ">=", "ge" -> Comparison.GE;
                default -> Comparison.CONTAINS;
            };
        }

        private void expectMore(Token after) throws FilterException {
            if (atEnd()) {
                throw new FilterException("Something is missing after \"" + after.text() + "\".", source.length());
            }
        }
    }

    private static boolean holds(Comparison comparison, int order) {
        return switch (comparison) {
            case EQ -> order == 0;
            case NE -> order != 0;
            case LT -> order < 0;
            case LE -> order <= 0;
            case GT -> order > 0;
            case GE -> order >= 0;
            case CONTAINS -> false;
        };
    }

    private static Long number(String text) {
        if (text == null || text.isEmpty()) {
            return null;
        }
        try {
            if (text.startsWith("0x") || text.startsWith("0X")) {
                return text.length() > 2 && text.length() <= 18 ? Long.parseUnsignedLong(text.substring(2), 16) : null;
            }
            return text.chars().allMatch(Character::isDigit) && text.length() <= 18 ? Long.parseLong(text) : null;
        } catch (NumberFormatException notANumber) {
            return null;
        }
    }

    private static List<Token> tokens(String text) throws FilterException {
        List<Token> tokens = new ArrayList<>();
        int i = 0;
        while (i < text.length()) {
            char c = text.charAt(i);
            if (Character.isWhitespace(c)) {
                i++;
                continue;
            }
            int start = i;
            if (c == '(') {
                tokens.add(new Token(Kind.OPEN, "(", i++));
            } else if (c == ')') {
                tokens.add(new Token(Kind.CLOSE, ")", i++));
            } else if (text.startsWith("&&", i)) {
                tokens.add(new Token(Kind.AND, "&&", i));
                i += 2;
            } else if (text.startsWith("||", i)) {
                tokens.add(new Token(Kind.OR, "||", i));
                i += 2;
            } else if (text.startsWith("==", i) || text.startsWith("!=", i) || text.startsWith("<=", i)
                    || text.startsWith(">=", i)) {
                tokens.add(new Token(Kind.OPERATOR, text.substring(i, i + 2), i));
                i += 2;
            } else if (c == '!') {
                tokens.add(new Token(Kind.NOT, "!", i++));
            } else if (c == '<' || c == '>') {
                tokens.add(new Token(Kind.OPERATOR, String.valueOf(c), i++));
            } else if (c == '=') {
                throw new FilterException("Use == to compare, not a single =.", i);
            } else if (c == '&' || c == '|') {
                throw new FilterException("Use " + c + c + " to join tests.", i);
            } else if (c == '"') {
                StringBuilder value = new StringBuilder();
                i++;
                boolean closed = false;
                while (i < text.length()) {
                    char d = text.charAt(i);
                    if (d == '\\' && i + 1 < text.length()) {
                        value.append(text.charAt(i + 1));
                        i += 2;
                    } else if (d == '"') {
                        closed = true;
                        i++;
                        break;
                    } else {
                        value.append(d);
                        i++;
                    }
                }
                if (!closed) {
                    throw new FilterException("The quoted text is not closed with \".", start);
                }
                tokens.add(new Token(Kind.STRING, value.toString(), start));
            } else {
                while (i < text.length() && !Character.isWhitespace(text.charAt(i))
                        && "()!=<>&|\"".indexOf(text.charAt(i)) < 0) {
                    i++;
                }
                String word = text.substring(start, i);
                String lower = word.toLowerCase(Locale.ROOT);
                Kind kind = switch (lower) {
                    case "and" -> Kind.AND;
                    case "or" -> Kind.OR;
                    case "not" -> Kind.NOT;
                    case "eq", "ne", "lt", "le", "gt", "ge", "contains" -> Kind.OPERATOR;
                    default -> Kind.WORD;
                };
                tokens.add(new Token(kind, kind == Kind.OPERATOR ? lower : word, start));
            }
        }
        return tokens;
    }

    // Values -----------------------------------------------------------------------------------

    /** The values of a field in a packet, as text; empty when the packet does not have the field. */
    static List<String> values(String field, Subject subject) {
        Dissection d = subject.facts();
        StreamContext stream = subject.stream();
        return switch (field) {
            case "problem" -> List.of(problem(subject.notes()) ? "1" : "0");
            case "frame.number" -> List.of(Integer.toString(subject.number()));
            case "frame.len" -> List.of(Integer.toString(d.originalLength));
            case "eth.src" -> optional(d.ethernetSource);
            case "eth.dst" -> optional(d.ethernetDestination);
            case "eth.addr" -> both(d.ethernetSource, d.ethernetDestination);
            case "eth.type" -> d.etherType < 0 ? List.of() : List.of(Integer.toString(d.etherType));
            case "ip.src" -> d.ipVersion == 4 ? optional(d.networkSource) : List.of();
            case "ip.dst" -> d.ipVersion == 4 ? optional(d.networkDestination) : List.of();
            case "ip.addr" -> d.ipVersion == 4 ? both(d.networkSource, d.networkDestination) : List.of();
            case "ip.ttl" -> d.ipVersion == 4 ? List.of(Integer.toString(d.timeToLive)) : List.of();
            case "ip.proto" -> d.ipVersion == 4 ? List.of(Integer.toString(d.ipProtocol)) : List.of();
            case "ipv6.src" -> d.ipVersion == 6 ? optional(d.networkSource) : List.of();
            case "ipv6.dst" -> d.ipVersion == 6 ? optional(d.networkDestination) : List.of();
            case "ipv6.addr" -> d.ipVersion == 6 ? both(d.networkSource, d.networkDestination) : List.of();
            case "tcp.port" -> d.tcp ? ports(d) : List.of();
            case "tcp.srcport" -> d.tcp && d.sourcePort >= 0 ? List.of(Integer.toString(d.sourcePort)) : List.of();
            case "tcp.dstport" -> d.tcp && d.destinationPort >= 0 ? List.of(Integer.toString(d.destinationPort)) : List.of();
            case "tcp.stream" -> d.tcp && stream != null ? List.of(Integer.toString(stream.streamId())) : List.of();
            case "tcp.len" -> d.tcp ? List.of(Integer.toString(d.transportLength)) : List.of();
            case "tcp.seq" -> d.tcp ? List.of(Long.toString(stream == null ? d.sequence
                    : stream.relativeSequence(d.sequence))) : List.of();
            case "tcp.ack" -> d.tcp ? List.of(Long.toString(stream == null ? d.acknowledgement
                    : stream.relativeAcknowledgement(d.acknowledgement))) : List.of();
            case "tcp.window_size_value" -> d.tcp ? List.of(Integer.toString(d.window)) : List.of();
            case "tcp.flags.syn" -> tcpFlag(d, Frames.SYN);
            case "tcp.flags.ack" -> tcpFlag(d, Frames.ACK);
            case "tcp.flags.fin" -> tcpFlag(d, Frames.FIN);
            case "tcp.flags.reset" -> tcpFlag(d, Frames.RST);
            case "tcp.flags.push" -> tcpFlag(d, Frames.PSH);
            case "tcp.analysis.retransmission" -> note(d, subject, PacketNote.TCP_RETRANSMISSION);
            case "tcp.analysis.duplicate_ack" -> note(d, subject, PacketNote.TCP_DUPLICATE_ACK);
            case "tcp.analysis.zero_window" -> note(d, subject, PacketNote.TCP_ZERO_WINDOW);
            case "udp.port" -> d.udp ? ports(d) : List.of();
            case "udp.srcport" -> d.udp && d.sourcePort >= 0 ? List.of(Integer.toString(d.sourcePort)) : List.of();
            case "udp.dstport" -> d.udp && d.destinationPort >= 0 ? List.of(Integer.toString(d.destinationPort)) : List.of();
            case "udp.stream" -> d.udp && stream != null ? List.of(Integer.toString(stream.streamId())) : List.of();
            case "icmp.type" -> d.has("icmp") && d.icmpType >= 0 ? List.of(Integer.toString(d.icmpType)) : List.of();
            case "dns.qry.name" -> d.has("dns") ? fromLayers(field, subject) : List.of();
            case "dns.qry.type" -> d.dnsQuestionType >= 0 ? List.of(Integer.toString(d.dnsQuestionType)) : List.of();
            case "dns.flags.response" -> d.dnsId >= 0 ? List.of(d.dnsResponse ? "1" : "0") : List.of();
            case "dns.flags.rcode" -> d.dnsId >= 0 && d.dnsResponse ? List.of(Integer.toString(d.dnsResponseCode))
                    : List.of();
            case "http.host" -> optional(d.httpHost);
            case "http.request.method" -> optional(d.httpMethod);
            case "http.request.uri" -> optional(d.httpUri);
            case "http.response.code" -> d.httpStatus >= 0 ? List.of(Integer.toString(d.httpStatus)) : List.of();
            case "http.server" -> optional(d.httpServer);
            case "http.user_agent" -> optional(d.httpUserAgent);
            case "http.content_type" -> optional(d.httpContentType);
            case "tls.handshake.extensions_server_name" -> optional(d.tlsServerName);
            case "tls.handshake.type" -> d.has("tls") ? fromLayers(field, subject) : List.of();
            case "dhcp.option.dhcp" -> d.dhcpMessageType >= 0 ? List.of(Integer.toString(d.dhcpMessageType))
                    : List.of();
            default -> fromLayers(field, subject);
        };
    }

    private static boolean problem(int notes) {
        for (PacketNote note : PacketNote.values()) {
            if (note.problem() && StreamTracker.has(notes, note)) {
                return true;
            }
        }
        return false;
    }

    private static List<String> note(Dissection d, Subject subject, PacketNote note) {
        return d.tcp ? List.of(StreamTracker.has(subject.notes(), note) ? "1" : "0") : List.of();
    }

    private static List<String> tcpFlag(Dissection d, int mask) {
        return d.tcp && d.sourcePort >= 0 ? List.of((d.tcpFlags & mask) != 0 ? "1" : "0") : List.of();
    }

    private static List<String> ports(Dissection d) {
        if (d.sourcePort < 0) {
            return List.of();
        }
        return List.of(Integer.toString(d.sourcePort), Integer.toString(d.destinationPort));
    }

    private static List<String> optional(String value) {
        return value == null ? List.of() : List.of(value);
    }

    private static List<String> both(String first, String second) {
        List<String> values = new ArrayList<>(2);
        if (first != null) {
            values.add(first);
        }
        if (second != null) {
            values.add(second);
        }
        return values;
    }

    /** Every value the decoded layers attach to this key, read from their filter expressions. */
    private static List<String> fromLayers(String key, Subject subject) {
        List<String> values = new ArrayList<>(2);
        for (PacketLayer layer : subject.layers()) {
            collect(key, layer.fields(), values);
        }
        return values;
    }

    private static void collect(String key, List<PacketField> fields, List<String> values) {
        for (PacketField field : fields) {
            if (key.equals(field.filterKey()) && field.filterExpression() != null) {
                String expression = field.filterExpression();
                String value = expression.substring(expression.indexOf("==") + 2).trim();
                if (value.length() >= 2 && value.startsWith("\"") && value.endsWith("\"")) {
                    value = value.substring(1, value.length() - 1).replace("\\\"", "\"").replace("\\\\", "\\");
                }
                values.add(value);
            }
            collect(key, field.children(), values);
        }
    }
}
