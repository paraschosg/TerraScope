package com.terrascope.ids;

import java.util.List;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Masks secrets in alert evidence before anyone sees it: FTP/POP3 passwords, IMAP and SMTP logins,
 * HTTP Basic and Bearer credentials, cookies, and password- or token-like form fields. An alert says
 * that a password crossed the network, never what it was. Evidence keeps line breaks, so a pattern
 * masks up to the end of its line.
 */
final class Redaction {

    static final String MASK = "••••••";

    /** Group 1 is kept, group 2 (the secret) masked. */
    private static final List<Pattern> SECRETS = List.of(
            Pattern.compile("(?im)^(\\s*PASS\\s+)(.+)$"),
            Pattern.compile("(?i)((?:proxy-)?authorization:\\s*\\S+\\s+)(\\S+)"),
            Pattern.compile("(?i)((?:set-)?cookie:\\s*)(.+)"),
            Pattern.compile("(?i)(AUTH\\s+(?:PLAIN|LOGIN|CRAM-MD5)\\s+)(\\S+)"),
            Pattern.compile("(?im)^(\\S+\\s+LOGIN\\s+\"?[^\\s\"]+\"?\\s+)(.+)$"),
            Pattern.compile("(?i)((?:password|passwd|pwd|pass|secret|token|api_?key|access_?token|auth)=)([^&\\s]+)"));

    private Redaction() {
    }

    static String mask(String text) {
        String out = text;
        for (Pattern secret : SECRETS) {
            Matcher m = secret.matcher(out);
            StringBuilder sb = new StringBuilder();
            while (m.find()) {
                m.appendReplacement(sb, Matcher.quoteReplacement(m.group(1) + MASK));
            }
            m.appendTail(sb);
            out = sb.toString();
        }
        return out;
    }

    /** Bytes as readable text: printable ASCII as is, line breaks kept, everything else as a dot. */
    static String readable(byte[] data, int from, int to) {
        StringBuilder out = new StringBuilder(Math.max(0, to - from));
        for (int i = Math.max(0, from); i < Math.min(to, data.length); i++) {
            int c = data[i] & 0xFF;
            if (c == '\n') {
                out.append('\n');
            } else if (c == '\r') {
                continue;
            } else if (c >= 0x20 && c < 0x7F) {
                out.append((char) c);
            } else {
                out.append('.');
            }
        }
        return out.toString();
    }
}
