package com.terrascope.ids.rules;

import java.io.ByteArrayOutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Pattern;
import java.util.regex.PatternSyntaxException;

/**
 * Reads Suricata rules. TerraScope runs a real subset of the language; a rule that uses anything
 * outside it is skipped with a plain reason, never run half-way. Supported: actions alert (and
 * drop/reject, reported as alerts: TerraScope only listens); protocols ip, tcp, udp, icmp, http, dns,
 * tls; addresses and ports with variables, lists, ranges and negation; {@code ->} and {@code <>};
 * msg, sid, rev, classtype, priority; content with nocase, offset, depth, distance, within,
 * startswith, endswith and fast_pattern; pcre; isdataat; sticky buffers and legacy modifiers for the
 * HTTP request (uri, host, method, user agent, headers, cookie, request line), status code and
 * response body, dns.query and tls.sni; flow, flags, dsize, urilen, itype, icode, ttl, ip_proto,
 * flowbits, threshold and detection_filter. reference, metadata, gid, target and tag are ignored.
 */
public final class RuleParser {

    /** What a line of a rules file turned out to be. */
    public sealed interface Result {
        record Parsed(Rule rule) implements Result {
        }

        record Skipped(long sid, String reason) implements Result {
        }

        /** Empty, a comment, or a disabled rule ({@code # alert …}). */
        record Blank() implements Result {
        }
    }

    private static final Set<String> IGNORED = Set.of("reference", "metadata", "gid", "target", "tag", "rawbytes",
            "fast_pattern", "rev", "sid", "msg", "classtype", "priority", "noalert");

    private static final Map<String, Buffer> STICKY = Map.ofEntries(
            Map.entry("http.uri", Buffer.HTTP_URI), Map.entry("http.uri.raw", Buffer.HTTP_URI),
            Map.entry("http.host", Buffer.HTTP_HOST), Map.entry("http.host.raw", Buffer.HTTP_HOST),
            Map.entry("http.method", Buffer.HTTP_METHOD), Map.entry("http.user_agent", Buffer.HTTP_USER_AGENT),
            Map.entry("http.header", Buffer.HTTP_HEADER), Map.entry("http.header.raw", Buffer.HTTP_HEADER),
            Map.entry("http.cookie", Buffer.HTTP_COOKIE), Map.entry("http.request_line", Buffer.HTTP_REQUEST_LINE),
            Map.entry("http.stat_code", Buffer.HTTP_STAT_CODE), Map.entry("http.response_body", Buffer.FILE_DATA),
            Map.entry("file_data", Buffer.FILE_DATA), Map.entry("file.data", Buffer.FILE_DATA),
            Map.entry("dns.query", Buffer.DNS_QUERY), Map.entry("dns_query", Buffer.DNS_QUERY),
            Map.entry("tls.sni", Buffer.TLS_SNI), Map.entry("tls_sni", Buffer.TLS_SNI),
            Map.entry("pkt_data", Buffer.PAYLOAD));

    private static final Map<String, Buffer> MODIFIERS = Map.ofEntries(
            Map.entry("http_uri", Buffer.HTTP_URI), Map.entry("http_raw_uri", Buffer.HTTP_URI),
            Map.entry("http_header", Buffer.HTTP_HEADER), Map.entry("http_raw_header", Buffer.HTTP_HEADER),
            Map.entry("http_method", Buffer.HTTP_METHOD), Map.entry("http_user_agent", Buffer.HTTP_USER_AGENT),
            Map.entry("http_host", Buffer.HTTP_HOST), Map.entry("http_raw_host", Buffer.HTTP_HOST),
            Map.entry("http_cookie", Buffer.HTTP_COOKIE), Map.entry("http_stat_code", Buffer.HTTP_STAT_CODE),
            Map.entry("http_server_body", Buffer.FILE_DATA));

    private RuleParser() {
    }

    /** A content as it is being built: modifiers follow the content they change. */
    private static final class ContentBuilder {
        byte[] pattern;
        boolean nocase;
        boolean negated;
        Buffer buffer;
        int offset = -1;
        int depth = -1;
        int distance = -1;
        int within = -1;
        boolean startsWith;
        boolean endsWith;
        boolean fastPattern;

        Match.Content build() {
            return new Match.Content(pattern, nocase, negated, buffer, offset, depth, distance, within, startsWith, endsWith,
                    fastPattern);
        }
    }

    public static Result parse(String line, Map<String, String> variables, String setId) {
        String text = line.strip();
        if (text.isEmpty() || text.startsWith("#")) {
            return new Result.Blank();
        }
        long sid = sidOf(text);
        try {
            return new Result.Parsed(parseRule(text, variables, setId));
        } catch (IllegalArgumentException e) {
            return new Result.Skipped(sid, e.getMessage());
        }
    }

    private static Rule parseRule(String text, Map<String, String> variables, String setId) {
        int open = text.indexOf('(');
        int close = text.lastIndexOf(')');
        if (open < 0 || close < open) {
            throw new IllegalArgumentException("not a rule (no options in brackets)");
        }
        List<String> header = headerTokens(text.substring(0, open));
        if (header.size() != 7) {
            throw new IllegalArgumentException("the rule header needs 7 parts, found " + header.size());
        }
        String action = header.get(0).toLowerCase(Locale.ROOT);
        switch (action) {
            case "alert", "drop", "reject", "rejectsrc", "rejectdst", "rejectboth" -> {
            }
            case "pass" -> throw new IllegalArgumentException("pass rules only silence other rules");
            default -> throw new IllegalArgumentException("unknown action " + action);
        }
        Rule.Protocol protocol = protocol(header.get(1));
        AddressSet source = AddressSet.parse(header.get(2), variables);
        PortSet sourcePorts = PortSet.parse(header.get(3), variables);
        String direction = header.get(4);
        if (!direction.equals("->") && !direction.equals("<>")) {
            throw new IllegalArgumentException("unknown direction " + direction);
        }
        AddressSet destination = AddressSet.parse(header.get(5), variables);
        PortSet destinationPorts = PortSet.parse(header.get(6), variables);

        List<Object> matches = new ArrayList<>();
        ContentBuilder last = null;
        Buffer sticky = null;
        Rule.Flow flow = Rule.Flow.NONE;
        Rule.Flags flags = null;
        Rule.Range dsize = null;
        Rule.Range urilen = null;
        Rule.Range itype = null;
        Rule.Range icode = null;
        Rule.Range ttl = null;
        int ipProto = -1;
        List<Rule.Flowbit> flowbits = new ArrayList<>();
        Rule.Threshold threshold = null;
        boolean noalert = false;
        long sid = 0;
        int rev = 0;
        String msg = "";
        String classtype = null;
        int priority = -1;

        for (String option : Lists.split(text.substring(open + 1, close), ';')) {
            int colon = option.indexOf(':');
            String name = (colon < 0 ? option : option.substring(0, colon)).strip().toLowerCase(Locale.ROOT);
            String value = colon < 0 ? "" : option.substring(colon + 1).strip();
            switch (name) {
                case "msg" -> msg = unquote(value);
                case "sid" -> sid = number(value, name);
                case "rev" -> rev = (int) number(value, name);
                case "classtype" -> classtype = value.strip();
                case "priority" -> priority = (int) number(value, name);
                case "content" -> {
                    last = new ContentBuilder();
                    String v = value;
                    if (v.startsWith("!")) {
                        last.negated = true;
                        v = v.substring(1).strip();
                    }
                    last.pattern = pattern(v);
                    if (last.pattern.length == 0) {
                        throw new IllegalArgumentException("empty content");
                    }
                    last.buffer = sticky == null ? Buffer.PAYLOAD : sticky;
                    matches.add(last);
                }
                case "nocase" -> requireContent(last, name).nocase = true;
                case "depth" -> requireContent(last, name).depth = (int) number(value, name);
                case "offset" -> requireContent(last, name).offset = (int) number(value, name);
                case "distance" -> requireContent(last, name).distance = (int) Math.max(0, number(value, name));
                case "within" -> requireContent(last, name).within = (int) number(value, name);
                case "startswith" -> requireContent(last, name).startsWith = true;
                case "endswith" -> requireContent(last, name).endsWith = true;
                case "fast_pattern" -> {
                    if (last != null) {
                        last.fastPattern = true;
                    }
                }
                case "pcre" -> matches.add(pcre(value, sticky == null ? Buffer.PAYLOAD : sticky));
                case "isdataat" -> matches.add(isDataAt(value, sticky == null ? Buffer.PAYLOAD : sticky));
                case "flow" -> flow = flow(value);
                case "flags" -> flags = flags(value);
                case "dsize" -> dsize = Rule.Range.parse(value);
                case "urilen" -> urilen = Rule.Range.parse(value);
                case "itype" -> itype = Rule.Range.parse(value);
                case "icode" -> icode = Rule.Range.parse(value);
                case "ttl" -> ttl = Rule.Range.parse(value);
                case "ip_proto" -> ipProto = ipProto(value);
                case "flowbits" -> {
                    Rule.Flowbit bit = flowbit(value);
                    if (bit == null) {
                        noalert = true;
                    } else {
                        flowbits.add(bit);
                    }
                }
                case "noalert" -> noalert = true;
                case "threshold" -> threshold = threshold(value, false);
                case "detection_filter" -> threshold = threshold(value, true);
                default -> {
                    if (STICKY.containsKey(name)) {
                        sticky = STICKY.get(name);
                    } else if (MODIFIERS.containsKey(name)) {
                        requireContent(last, name).buffer = MODIFIERS.get(name);
                    } else if (!IGNORED.contains(name)) {
                        throw new IllegalArgumentException("uses " + name + ", which TerraScope does not support");
                    }
                }
            }
        }
        if (sid <= 0) {
            throw new IllegalArgumentException("has no sid");
        }
        List<Match> built = new ArrayList<>();
        for (Object m : matches) {
            built.add(m instanceof ContentBuilder b ? b.build() : (Match) m);
        }
        Classifications.Classification classification = Classifications.of(classtype);
        return new Rule(action, protocol, source, sourcePorts, direction.equals("<>"), destination, destinationPorts,
                built, flow, flags, dsize, urilen, itype, icode, ttl, ipProto, flowbits, threshold, noalert, sid, rev, msg,
                classtype, priority > 0 ? priority : classification.priority(), classification.description(), text, setId);
    }

    private static ContentBuilder requireContent(ContentBuilder last, String name) {
        if (last == null) {
            throw new IllegalArgumentException(name + " without a content before it");
        }
        return last;
    }

    private static Rule.Protocol protocol(String text) {
        return switch (text.toLowerCase(Locale.ROOT)) {
            case "ip", "pkthdr" -> Rule.Protocol.IP;
            case "tcp", "tcp-pkt", "tcp-stream" -> Rule.Protocol.TCP;
            case "udp" -> Rule.Protocol.UDP;
            case "icmp" -> Rule.Protocol.ICMP;
            case "http", "http1" -> Rule.Protocol.HTTP;
            case "dns" -> Rule.Protocol.DNS;
            case "tls" -> Rule.Protocol.TLS;
            default -> throw new IllegalArgumentException("needs Suricata's " + text + " parser");
        };
    }

    /** The rule header split at spaces outside brackets. */
    private static List<String> headerTokens(String header) {
        List<String> tokens = new ArrayList<>();
        StringBuilder current = new StringBuilder();
        int depth = 0;
        for (char c : header.strip().toCharArray()) {
            if (c == '[') {
                depth++;
            } else if (c == ']') {
                depth--;
            }
            if (Character.isWhitespace(c) && depth == 0) {
                if (!current.isEmpty()) {
                    tokens.add(current.toString());
                    current.setLength(0);
                }
            } else if (!Character.isWhitespace(c)) {
                current.append(c);
            }
        }
        if (!current.isEmpty()) {
            tokens.add(current.toString());
        }
        return tokens;
    }

    /** {@code "abc|0d 0a|def"} → bytes; escapes \" \; \\ \: inside the quotes. */
    static byte[] pattern(String value) {
        String v = value.strip();
        if (v.length() < 2 || !v.startsWith("\"") || !v.endsWith("\"")) {
            throw new IllegalArgumentException("content must be in quotes: " + value);
        }
        v = v.substring(1, v.length() - 1);
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        boolean hex = false;
        StringBuilder hexDigits = new StringBuilder();
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '|') {
                if (hex) {
                    if (hexDigits.length() % 2 != 0) {
                        throw new IllegalArgumentException("odd number of hex digits in content");
                    }
                    for (int j = 0; j < hexDigits.length(); j += 2) {
                        out.write(Integer.parseInt(hexDigits.substring(j, j + 2), 16));
                    }
                    hexDigits.setLength(0);
                }
                hex = !hex;
                continue;
            }
            if (hex) {
                if (Character.isWhitespace(c)) {
                    continue;
                }
                if (Character.digit(c, 16) < 0) {
                    throw new IllegalArgumentException("bad hex digit '" + c + "' in content");
                }
                hexDigits.append(c);
                continue;
            }
            if (c == '\\' && i + 1 < v.length()) {
                c = v.charAt(++i);
            }
            if (c > 0xFF) {
                throw new IllegalArgumentException("content has characters outside Latin-1");
            }
            out.write(c);
        }
        if (hex) {
            throw new IllegalArgumentException("unclosed hex in content");
        }
        return out.toByteArray();
    }

    private static Match.Pcre pcre(String value, Buffer sticky) {
        String v = value.strip();
        boolean negated = false;
        if (v.startsWith("!")) {
            negated = true;
            v = v.substring(1).strip();
        }
        v = unquote(v);
        if (!v.startsWith("/")) {
            throw new IllegalArgumentException("pcre must look like \"/…/flags\"");
        }
        int end = v.lastIndexOf('/');
        if (end <= 0) {
            throw new IllegalArgumentException("pcre must look like \"/…/flags\"");
        }
        String body = v.substring(1, end);
        String modifiers = v.substring(end + 1);
        int javaFlags = 0;
        boolean relative = false;
        Buffer buffer = sticky;
        for (char m : modifiers.toCharArray()) {
            switch (m) {
                case 'i' -> javaFlags |= Pattern.CASE_INSENSITIVE;
                case 's' -> javaFlags |= Pattern.DOTALL;
                case 'm' -> javaFlags |= Pattern.MULTILINE;
                case 'x' -> javaFlags |= Pattern.COMMENTS;
                case 'R' -> relative = true;
                case 'U', 'I' -> buffer = Buffer.HTTP_URI;
                case 'H', 'D' -> buffer = Buffer.HTTP_HEADER;
                case 'M' -> buffer = Buffer.HTTP_METHOD;
                case 'V' -> buffer = Buffer.HTTP_USER_AGENT;
                case 'W', 'Z' -> buffer = Buffer.HTTP_HOST;
                case 'C', 'K' -> buffer = Buffer.HTTP_COOKIE;
                case 'S' -> buffer = Buffer.HTTP_STAT_CODE;
                case 'Q' -> buffer = Buffer.FILE_DATA;
                case 'O', 'G', 'A', 'E' -> {
                    // Engine hints and anchoring flags Java handles itself.
                }
                default -> throw new IllegalArgumentException("uses the pcre flag " + m + ", which TerraScope does not support");
            }
        }
        try {
            return new Match.Pcre(Pattern.compile(body, javaFlags), negated, relative, buffer);
        } catch (PatternSyntaxException e) {
            throw new IllegalArgumentException("its pcre is not understood by Java: " + e.getDescription());
        }
    }

    private static Match.IsDataAt isDataAt(String value, Buffer buffer) {
        String v = value.strip();
        boolean negated = v.startsWith("!");
        if (negated) {
            v = v.substring(1).strip();
        }
        List<String> parts = Lists.split(v);
        boolean relative = parts.size() > 1 && parts.get(1).equalsIgnoreCase("relative");
        if (parts.size() > 1 && !relative && !parts.get(1).equalsIgnoreCase("rawbytes")) {
            throw new IllegalArgumentException("uses isdataat with " + parts.get(1));
        }
        return new Match.IsDataAt((int) number(parts.getFirst(), "isdataat"), negated, relative, buffer);
    }

    private static Rule.Flow flow(String value) {
        boolean toServer = false;
        boolean toClient = false;
        boolean established = false;
        boolean notEstablished = false;
        for (String part : Lists.split(value)) {
            switch (part.toLowerCase(Locale.ROOT)) {
                case "to_server", "from_client" -> toServer = true;
                case "to_client", "from_server" -> toClient = true;
                case "established" -> established = true;
                case "not_established" -> notEstablished = true;
                case "stateless", "only_stream", "no_stream", "only_frag", "no_frag" -> {
                }
                default -> throw new IllegalArgumentException("uses flow:" + part);
            }
        }
        return new Rule.Flow(toServer, toClient, established, notEstablished);
    }

    private static Rule.Flags flags(String value) {
        List<String> parts = Lists.split(value);
        char mode = '=';
        int bits = 0;
        for (char c : parts.getFirst().toCharArray()) {
            switch (Character.toUpperCase(c)) {
                case '+', '*', '!' -> mode = c;
                case 'F' -> bits |= 0x01;
                case 'S' -> bits |= 0x02;
                case 'R' -> bits |= 0x04;
                case 'P' -> bits |= 0x08;
                case 'A' -> bits |= 0x10;
                case 'U' -> bits |= 0x20;
                case 'E', '2' -> bits |= 0x40;
                case 'C', '1' -> bits |= 0x80;
                case '0' -> {
                }
                default -> throw new IllegalArgumentException("unknown TCP flag " + c);
            }
        }
        int ignore = 0;
        if (parts.size() > 1) {
            for (char c : parts.get(1).toCharArray()) {
                switch (Character.toUpperCase(c)) {
                    case 'F' -> ignore |= 0x01;
                    case 'S' -> ignore |= 0x02;
                    case 'R' -> ignore |= 0x04;
                    case 'P' -> ignore |= 0x08;
                    case 'A' -> ignore |= 0x10;
                    case 'U' -> ignore |= 0x20;
                    case 'E', '2' -> ignore |= 0x40;
                    case 'C', '1' -> ignore |= 0x80;
                    default -> {
                    }
                }
            }
        }
        return new Rule.Flags(bits, mode, ignore);
    }

    private static int ipProto(String value) {
        String v = value.strip().toLowerCase(Locale.ROOT);
        return switch (v) {
            case "tcp" -> 6;
            case "udp" -> 17;
            case "icmp" -> 1;
            case "ipv6-icmp", "icmpv6" -> 58;
            case "igmp" -> 2;
            case "gre" -> 47;
            case "esp" -> 50;
            default -> {
                if (v.startsWith("!") || v.startsWith("<") || v.startsWith(">")) {
                    throw new IllegalArgumentException("uses ip_proto:" + value);
                }
                yield (int) number(v, "ip_proto");
            }
        };
    }

    /** @return null for {@code flowbits:noalert} */
    private static Rule.Flowbit flowbit(String value) {
        List<String> parts = Lists.split(value);
        String operation = parts.getFirst().toLowerCase(Locale.ROOT);
        if (operation.equals("noalert")) {
            return null;
        }
        if (!Set.of("set", "unset", "toggle", "isset", "isnotset").contains(operation) || parts.size() < 2) {
            throw new IllegalArgumentException("uses flowbits:" + value);
        }
        String names = parts.get(1);
        boolean all = names.contains("&");
        return new Rule.Flowbit(operation, List.of(names.split("[|&]")), all);
    }

    private static Rule.Threshold threshold(String value, boolean filter) {
        String type = filter ? "filter" : null;
        Boolean bySource = null;
        int count = -1;
        int seconds = -1;
        for (String part : Lists.split(value)) {
            String[] kv = part.strip().split("\\s+", 2);
            if (kv.length < 2) {
                throw new IllegalArgumentException("threshold part \"" + part + "\" is not understood");
            }
            switch (kv[0].toLowerCase(Locale.ROOT)) {
                case "type" -> type = kv[1].toLowerCase(Locale.ROOT);
                case "track" -> {
                    String track = kv[1].toLowerCase(Locale.ROOT);
                    if (!track.equals("by_src") && !track.equals("by_dst")) {
                        throw new IllegalArgumentException("uses threshold tracking " + track);
                    }
                    bySource = track.equals("by_src");
                }
                case "count" -> count = (int) number(kv[1], "count");
                case "seconds" -> seconds = (int) number(kv[1], "seconds");
                default -> throw new IllegalArgumentException("uses threshold " + kv[0]);
            }
        }
        if (type == null || !Set.of("limit", "threshold", "both", "filter").contains(type) || bySource == null
                || count <= 0 || seconds <= 0) {
            throw new IllegalArgumentException("its threshold is incomplete");
        }
        return new Rule.Threshold(type, bySource, count, seconds);
    }

    private static long number(String value, String name) {
        try {
            return Long.parseLong(value.strip());
        } catch (NumberFormatException e) {
            throw new IllegalArgumentException(name + " is not a number: " + value);
        }
    }

    /** Removes surrounding quotes and the escapes \" \; \\. */
    static String unquote(String value) {
        String v = value.strip();
        if (v.length() >= 2 && v.startsWith("\"") && v.endsWith("\"")) {
            v = v.substring(1, v.length() - 1);
        }
        StringBuilder out = new StringBuilder(v.length());
        for (int i = 0; i < v.length(); i++) {
            char c = v.charAt(i);
            if (c == '\\' && i + 1 < v.length() && "\";\\:".indexOf(v.charAt(i + 1)) >= 0) {
                c = v.charAt(++i);
            }
            out.append(c);
        }
        return out.toString();
    }

    /** The sid even of a rule that cannot be parsed, for the skipped list; 0 when none. */
    static long sidOf(String text) {
        java.util.regex.Matcher m = Pattern.compile("[;( ]\\s*sid\\s*:\\s*(\\d+)").matcher(text);
        return m.find() ? Long.parseLong(m.group(1)) : 0;
    }
}
