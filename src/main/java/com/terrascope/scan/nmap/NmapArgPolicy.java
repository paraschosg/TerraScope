package com.terrascope.scan.nmap;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.function.Predicate;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The allow-list for nmap options typed by the user. Default deny: an argument passes only when
 * it is, character for character, one of the options below and its value passes that option's
 * check. Immutable.
 *
 * <p>An allow-list, because a block-list cannot work: nmap accepts unique abbreviations of long
 * options ({@code --datad}), long options with one dash ({@code -datadir}) and values glued to
 * short options ({@code -oN/path}), so there is no finite list of spellings to block.
 *
 * <p>Never reachable through user options:
 * <ul>
 *   <li>writing files, and the output format, which the application owns;</li>
 *   <li>reading files chosen by the caller: target lists, data directories, script arguments;</li>
 *   <li>scripts by path, by wildcard or by category, and scripts that are not marked safe;</li>
 *   <li>targets: they only come from the validated target field;</li>
 *   <li>what the scan request already says: ports, ping sweep, IPv6;</li>
 *   <li>spoofing, evasion and privilege overrides;</li>
 *   <li>a forced pace: {@code -T5}, {@code --min-rate}, {@code --min-parallelism}.</li>
 * </ul>
 */
public final class NmapArgPolicy {

    /** Highest value accepted for {@code --max-rate}. */
    public static final int MAX_RATE = 2_000;

    private static final int MAX_ARGUMENTS = 40;
    private static final int MAX_ARGUMENT_LENGTH = 300;
    private static final String FORBIDDEN_CHARACTERS = "\"'`\\/|&;<>^%$!*?()[]{}~#@";

    /** An argument that is not on the allow-list. */
    public static final class RejectedException extends RuntimeException {

        private final String argument;
        private final int index;
        private final String reason;

        RejectedException(String argument, int index, String reason) {
            super("The Nmap option \"" + abbreviate(argument) + "\" cannot be used. " + reason);
            this.argument = argument;
            this.index = index;
            this.reason = reason;
        }

        /** The rejected argument as given. */
        public String argument() {
            return argument;
        }

        /** Its index in the list that was checked; -1 when the list as a whole was rejected. */
        public int index() {
            return index;
        }

        /** Why, as a sentence for the user. */
        public String reason() {
            return reason;
        }
    }

    private static final Set<String> FLAGS = Set.of(
            "-sT", "-sS", "-sU", "-sV",
            "-Pn", "-PE", "-PP", "-PM", "-PR",
            "-n", "-R", "-O", "-r",
            "-T0", "-T1", "-T2", "-T3", "-T4",
            "--open", "--reason", "--traceroute", "--system-dns",
            "--version-light", "--version-all", "--osscan-limit", "--osscan-guess",
            "--unprivileged", "--defeat-rst-ratelimit");

    /** Flags with a value glued to them: -PS, -PS22,80,443. */
    private static final Pattern PING_PORTS = Pattern.compile("-P[SAUY](?:[0-9][0-9,\\-]{0,200})?");
    private static final Pattern GLUED_PORTS = Pattern.compile("-p(?:-|[0-9].*)");
    private static final Pattern TIME = Pattern.compile("\\d{1,6}(?:\\.\\d{1,3})?(?:ms|s|m|h)?");
    private static final Pattern ADAPTER = Pattern.compile("[A-Za-z][A-Za-z0-9_]{0,31}");
    private static final Pattern SCRIPT_NAME = Pattern.compile("[a-z0-9][a-z0-9\\-_]{1,60}");
    private static final Pattern IPV4_LIST =
            Pattern.compile("\\d{1,3}(?:\\.\\d{1,3}){3}(?:,\\d{1,3}(?:\\.\\d{1,3}){3}){0,7}");
    private static final Pattern SCRIPT_ENTRY =
            Pattern.compile("filename\\s*=\\s*\"([^\"]+?)\\.nse\"\\s*,\\s*categories\\s*=\\s*\\{([^}]*)}");
    private static final Pattern SCRIPT_CATEGORY = Pattern.compile("\"([a-z]+)\"");

    /** A script is refused when it belongs to any of these, whatever else it belongs to. */
    private static final Set<String> FORBIDDEN_CATEGORIES =
            Set.of("intrusive", "exploit", "dos", "brute", "malware", "fuzzer", "vuln", "external", "broadcast");

    private static final Map<String, String> REFUSED = refused();

    private final Map<String, Predicate<String>> valued = new HashMap<>();
    private final Map<String, Set<String>> scriptCategories;

    /**
     * @param scriptCategories categories of every installed script by its name without ".nse",
     *                         from {@link #parseScriptDatabase}; empty when nmap is not installed,
     *                         and then no script can be named
     */
    public NmapArgPolicy(Map<String, Set<String>> scriptCategories) {
        this.scriptCategories = Map.copyOf(scriptCategories);
        valued.put("--max-retries", wholeNumber(0, 10));
        valued.put("--version-intensity", wholeNumber(0, 9));
        valued.put("--max-rate", wholeNumber(1, MAX_RATE));
        valued.put("--max-parallelism", wholeNumber(1, 256));
        valued.put("--min-hostgroup", wholeNumber(1, 1024));
        valued.put("--max-hostgroup", wholeNumber(1, 1024));
        valued.put("--max-os-tries", wholeNumber(1, 5));
        valued.put("--ttl", wholeNumber(1, 255));
        for (String option : List.of("--host-timeout", "--scan-delay", "--max-scan-delay", "--min-rtt-timeout",
                "--max-rtt-timeout", "--initial-rtt-timeout", "--script-timeout")) {
            valued.put(option, value -> TIME.matcher(value).matches());
        }
        valued.put("-e", value -> ADAPTER.matcher(value).matches());
        valued.put("--dns-servers", value -> IPV4_LIST.matcher(value).matches());
        valued.put("--script", this::namesSafeScripts);
    }

    private static Map<String, String> refused() {
        Map<String, String> reasons = new HashMap<>();
        String ownsOutput = "TerraScope reads nmap's results itself and owns its output.";
        for (String option : List.of("-oN", "-oG", "-oX", "-oS", "-oA", "-oJ", "-oM", "-oH", "--append-output")) {
            reasons.put(option, "It writes files. " + ownsOutput);
        }
        for (String option : List.of("--stats-every", "-v", "-vv", "-d", "--noninteractive", "--no-stylesheet",
                "--webxml", "--stylesheet")) {
            reasons.put(option, ownsOutput);
        }
        for (String option : List.of("-iL", "--excludefile", "--resume", "--script-args-file", "--datadir",
                "--servicedb", "--versiondb")) {
            reasons.put(option, "It makes nmap read a file.");
        }
        reasons.put("--script-args", "Script arguments can point scripts at files on this computer.");
        reasons.put("--script-updatedb", "It changes the nmap installation.");
        reasons.put("--script-trace", "It dumps raw traffic.");
        reasons.put("--packet-trace", "It dumps raw traffic.");
        reasons.put("-iR", "Random addresses on the internet are never scanned.");
        reasons.put("--exclude", "Write exclusions into the target field, like !192.168.1.1.");
        reasons.put("-A", "Name the single options instead (-sV, -O, --traceroute), so that each one is checked.");
        reasons.put("-sC", "Script categories are not accepted. Name the scripts with --script.");
        for (String option : List.of("-p", "--top-ports", "-F")) {
            reasons.put(option, "Ports are chosen in the ports field.");
        }
        reasons.put("-sn", "Choose the ping sweep profile, or switch port scanning off, instead.");
        reasons.put("-6", "TerraScope adds it by itself when the targets are IPv6 addresses.");
        for (String option : List.of("-T5", "--min-rate", "--min-parallelism")) {
            reasons.put(option, "It forces a pace that can overwhelm devices. Choose the Fast timing instead.");
        }
        for (String option : List.of("-S", "-D", "--spoof-mac", "--proxies", "--proxy", "--data", "--data-string",
                "--data-hex", "--data-length", "--ip-options", "--badsum", "-f", "--mtu", "-g", "--source-port",
                "-sI", "-b", "--send-eth", "--send-ip", "--privileged", "--adler32")) {
            reasons.put(option, "Spoofing, evasion and privilege overrides are not available.");
        }
        return Map.copyOf(reasons);
    }

    /**
     * Checks every argument.
     *
     * @return the arguments, one list element each, exactly as they go into the command line
     * @throws RejectedException for the first argument that is not on the allow-list
     */
    public List<String> validate(List<String> arguments) {
        if (arguments.size() > MAX_ARGUMENTS) {
            throw new RejectedException(arguments.size() + " options", -1,
                    "At most " + MAX_ARGUMENTS + " extra options can be given.");
        }
        List<String> accepted = new ArrayList<>();
        for (int i = 0; i < arguments.size(); i++) {
            String argument = arguments.get(i);
            requirePlainCharacters(argument, i);
            if (!argument.startsWith("-")) {
                throw new RejectedException(argument, i, "Targets belong into the target field; options start with -.");
            }
            if (argument.equals("--")) {
                throw new RejectedException(argument, i, "TerraScope adds it by itself.");
            }
            int equals = argument.indexOf('=');
            boolean gluedValue = argument.startsWith("--") && equals > 0;
            String name = gluedValue ? argument.substring(0, equals) : argument;
            Predicate<String> check = valued.get(name);
            if (FLAGS.contains(argument) || PING_PORTS.matcher(argument).matches()) {
                accepted.add(argument);
            } else if (check != null && gluedValue) {
                requireAcceptable(check, argument.substring(equals + 1), name, argument, i);
                accepted.add(argument);
            } else if (check != null) {
                if (i + 1 >= arguments.size()) {
                    throw new RejectedException(argument, i, "It needs a value.");
                }
                String value = arguments.get(i + 1);
                requirePlainCharacters(value, i + 1);
                requireAcceptable(check, value, name, value, i + 1);
                accepted.add(name);
                accepted.add(value);
                i++;
            } else {
                throw new RejectedException(argument, i, reasonAgainst(argument, name));
            }
        }
        return accepted;
    }

    private static void requireAcceptable(Predicate<String> check, String value, String option, String shown,
                                          int index) {
        if (!check.test(value)) {
            throw new RejectedException(shown, index, "\"" + abbreviate(value) + "\" is not a value " + option
                    + " accepts here.");
        }
    }

    private static String reasonAgainst(String argument, String name) {
        String known = REFUSED.get(name);
        if (known != null) {
            return known;
        }
        if (GLUED_PORTS.matcher(argument).matches()) {
            return REFUSED.get("-p");
        }
        if (argument.startsWith("-o")) {
            return "It looks like an output option. " + REFUSED.get("-v");
        }
        if (argument.startsWith("-i")) {
            return "It looks like an option that reads a file.";
        }
        String given = argument.toLowerCase(Locale.ROOT).replaceFirst("^-+", "");
        int equals = given.indexOf('=');
        String givenName = equals > 0 ? given.substring(0, equals) : given;
        for (Map.Entry<String, String> refused : REFUSED.entrySet()) {
            String bare = refused.getKey().replaceFirst("^-+", "");
            if (bare.length() > 2 && givenName.length() >= 3 && bare.startsWith(givenName)) {
                return "It abbreviates " + refused.getKey() + ". " + refused.getValue();
            }
        }
        return "It is not among the options TerraScope passes on.";
    }

    /** Printable ASCII without anything that matters to a shell, to Windows command lines or to paths. */
    private static void requirePlainCharacters(String argument, int index) {
        if (argument == null || argument.isEmpty()) {
            throw new RejectedException(String.valueOf(argument), index, "It is empty.");
        }
        if (argument.length() > MAX_ARGUMENT_LENGTH) {
            throw new RejectedException(argument, index, "It is longer than " + MAX_ARGUMENT_LENGTH + " characters.");
        }
        for (int i = 0; i < argument.length(); i++) {
            char c = argument.charAt(i);
            if (c <= 0x20 || c >= 0x7F || FORBIDDEN_CHARACTERS.indexOf(c) >= 0) {
                String shown = c <= 0x20 || c >= 0x7F ? "the character with code " + (int) c : "the character " + c;
                throw new RejectedException(argument, index, "It contains " + shown + ", which options cannot have.");
            }
        }
    }

    /** Every name is an installed script that is marked safe and belongs to no forbidden category. */
    private boolean namesSafeScripts(String value) {
        if (value.isEmpty()) {
            return false;
        }
        for (String name : value.split(",", -1)) {
            if (!SCRIPT_NAME.matcher(name).matches() || !isSafe(scriptCategories.get(name))) {
                return false;
            }
        }
        return true;
    }

    private static boolean isSafe(Set<String> categories) {
        return categories != null && categories.contains("safe")
                && categories.stream().noneMatch(FORBIDDEN_CATEGORIES::contains);
    }

    /**
     * The scripts of a category that may be named, sorted. This is how a category is offered: as
     * an explicit list of names that each passed the check.
     */
    public List<String> safeScripts(String category) {
        return scriptCategories.entrySet().stream()
                .filter(script -> script.getValue().contains(category) && isSafe(script.getValue()))
                .map(Map.Entry::getKey)
                .filter(name -> SCRIPT_NAME.matcher(name).matches())
                .sorted()
                .toList();
    }

    /**
     * Reads nmap's {@code scripts/script.db}, whose entries look like
     * {@code Entry { filename = "afp-ls.nse", categories = { "discovery", "safe", } }}.
     *
     * @return categories by script name without ".nse"
     */
    public static Map<String, Set<String>> parseScriptDatabase(String text) {
        Map<String, Set<String>> scripts = new HashMap<>();
        Matcher entry = SCRIPT_ENTRY.matcher(text);
        while (entry.find()) {
            Set<String> categories = new HashSet<>();
            Matcher category = SCRIPT_CATEGORY.matcher(entry.group(2));
            while (category.find()) {
                categories.add(category.group(1));
            }
            scripts.put(entry.group(1), Set.copyOf(categories));
        }
        return scripts;
    }

    private static Predicate<String> wholeNumber(int lowest, int highest) {
        return value -> {
            boolean digitsOnly = !value.isEmpty() && value.length() <= 6
                    && value.chars().allMatch(c -> c >= '0' && c <= '9');
            return digitsOnly && Integer.parseInt(value) >= lowest && Integer.parseInt(value) <= highest;
        };
    }

    private static String abbreviate(String text) {
        String printable = String.valueOf(text).replaceAll("\\p{Cntrl}", "?");
        return printable.length() > 60 ? printable.substring(0, 60) + "…" : printable;
    }
}
