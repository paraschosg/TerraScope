package com.terrascope.ids;

import com.terrascope.ids.rules.Rule;
import com.terrascope.ids.rules.RuleIndex;
import com.terrascope.ids.rules.RuleParser;
import com.terrascope.model.ids.RuleSet;

import java.io.IOException;
import java.io.InputStream;
import java.io.Reader;
import java.io.Writer;
import java.lang.System.Logger.Level;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;
import java.util.Objects;
import java.util.Properties;
import java.util.stream.Stream;

/**
 * The rule sets: TerraScope's built-in rules (a resource) and the files the user imported, kept as
 * copies in {@code <home>\ids\rules}. Which sets and detectors are switched on is kept in
 * {@code <home>\ids\state.properties}. Parses with the variables given (HOME_NET from this
 * computer's networks) and builds the {@link RuleIndex} of every enabled set. Thread-safe.
 */
final class RuleStore {

    private static final System.Logger LOG = System.getLogger(RuleStore.class.getName());
    static final String BUILT_IN = "builtin";
    static final String BUILT_IN_RESOURCE = "terrascope.rules";

    private record Loaded(RuleSet set, List<Rule> rules) {
    }

    private final Path folder;
    private final Map<String, Loaded> sets = new LinkedHashMap<>();
    private final Properties state = new Properties();
    private Map<String, String> variables;
    private volatile RuleIndex index = new RuleIndex(List.of());

    /** @param folder {@code <home>\ids}; null keeps nothing on disk (tests, sample data) */
    RuleStore(Path folder, Map<String, String> variables) {
        this.folder = folder;
        this.variables = Map.copyOf(variables);
        readState();
        reload();
    }

    synchronized void setVariables(Map<String, String> fresh) {
        if (!fresh.equals(variables)) {
            variables = Map.copyOf(fresh);
            reload();
        }
    }

    RuleIndex index() {
        return index;
    }

    synchronized List<RuleSet> sets() {
        return sets.values().stream().map(Loaded::set).toList();
    }

    synchronized boolean detectorEnabled(String id) {
        return !"false".equals(state.getProperty("detector." + id));
    }

    synchronized void setDetectorEnabled(String id, boolean enabled) {
        state.setProperty("detector." + id, Boolean.toString(enabled));
        writeState();
    }

    synchronized void setEnabled(String id, boolean enabled) {
        Loaded loaded = sets.get(id);
        if (loaded == null) {
            throw new IllegalArgumentException("No rule set " + id);
        }
        state.setProperty("set." + id, Boolean.toString(enabled));
        writeState();
        sets.put(id, new Loaded(loaded.set().withEnabled(enabled), loaded.rules()));
        rebuild();
    }

    /** Copies the file in, parses it, and returns the new set. */
    synchronized RuleSet importFile(Path file) throws IOException {
        String text = Files.readString(file, StandardCharsets.UTF_8);
        String base = Objects.requireNonNull(file.getFileName()).toString();
        String id = "file:" + base.toLowerCase(Locale.ROOT).replaceAll("[^a-z0-9._-]", "_");
        Loaded loaded = parse(id, base, false, true, text);
        if (loaded.set().rules() == 0) {
            throw new IllegalArgumentException(loaded.set().skippedCount() == 0 ? "The file has no rules."
                    : "None of its " + loaded.set().skippedCount() + " rules can run in TerraScope.");
        }
        if (folder != null) {
            Path rules = Files.createDirectories(folder.resolve("rules"));
            Files.writeString(rules.resolve(id.substring(5)), text, StandardCharsets.UTF_8);
        }
        state.setProperty("set." + id, "true");
        writeState();
        sets.put(id, loaded);
        rebuild();
        return loaded.set();
    }

    synchronized void remove(String id) throws IOException {
        Loaded loaded = sets.get(id);
        if (loaded == null) {
            return;
        }
        if (loaded.set().builtIn()) {
            throw new IllegalArgumentException("TerraScope's own rules cannot be removed; switch them off instead.");
        }
        if (folder != null) {
            Files.deleteIfExists(folder.resolve("rules").resolve(id.substring(5)));
        }
        state.remove("set." + id);
        writeState();
        sets.remove(id);
        rebuild();
    }

    private void reload() {
        sets.clear();
        try (InputStream in = RuleStore.class.getResourceAsStream(BUILT_IN_RESOURCE)) {
            String text = in == null ? "" : new String(in.readAllBytes(), StandardCharsets.UTF_8);
            sets.put(BUILT_IN, parse(BUILT_IN, "TerraScope rules", true, enabled(BUILT_IN), text));
        } catch (IOException e) {
            LOG.log(Level.WARNING, "The built-in rules could not be read", e);
        }
        if (folder != null && Files.isDirectory(folder.resolve("rules"))) {
            try (Stream<Path> files = Files.list(folder.resolve("rules"))) {
                for (Path file : files.sorted().toList()) {
                    String name = Objects.requireNonNull(file.getFileName()).toString();
                    String id = "file:" + name;
                    try {
                        sets.put(id, parse(id, name, false, enabled(id), Files.readString(file, StandardCharsets.UTF_8)));
                    } catch (IOException e) {
                        LOG.log(Level.WARNING, "Rules file " + file + " could not be read", e);
                    }
                }
            } catch (IOException e) {
                LOG.log(Level.WARNING, "The rules folder could not be listed", e);
            }
        }
        rebuild();
    }

    private boolean enabled(String id) {
        return !"false".equals(state.getProperty("set." + id));
    }

    private Loaded parse(String id, String name, boolean builtIn, boolean enabled, String text) {
        List<Rule> rules = new ArrayList<>();
        List<RuleSet.Skipped> skipped = new ArrayList<>();
        int skippedCount = 0;
        int lineNumber = 0;
        StringBuilder pending = new StringBuilder();
        for (String raw : text.split("\r?\n", -1)) {
            lineNumber++;
            // Rules may continue on the next line after a trailing backslash.
            if (raw.endsWith("\\")) {
                pending.append(raw, 0, raw.length() - 1);
                continue;
            }
            String line = pending + raw;
            pending.setLength(0);
            switch (RuleParser.parse(line, variables, id)) {
                case RuleParser.Result.Parsed p -> rules.add(p.rule());
                case RuleParser.Result.Skipped s -> {
                    skippedCount++;
                    if (skipped.size() < RuleSet.SKIPPED_SHOWN) {
                        skipped.add(new RuleSet.Skipped(lineNumber, s.sid(), s.reason()));
                    }
                }
                case RuleParser.Result.Blank b -> {
                }
            }
        }
        return new Loaded(new RuleSet(id, name, builtIn, enabled, rules.size(), skipped, skippedCount), rules);
    }

    private void rebuild() {
        List<Rule> all = new ArrayList<>();
        for (Loaded loaded : sets.values()) {
            if (loaded.set().enabled()) {
                all.addAll(loaded.rules());
            }
        }
        index = new RuleIndex(all);
    }

    private void readState() {
        if (folder == null) {
            return;
        }
        Path file = folder.resolve("state.properties");
        if (Files.isRegularFile(file)) {
            try (Reader reader = Files.newBufferedReader(file, StandardCharsets.UTF_8)) {
                state.load(reader);
            } catch (IOException e) {
                LOG.log(Level.WARNING, "IDS settings could not be read", e);
            }
        }
    }

    private void writeState() {
        if (folder == null) {
            return;
        }
        try {
            Files.createDirectories(folder);
            try (Writer writer = Files.newBufferedWriter(folder.resolve("state.properties"), StandardCharsets.UTF_8)) {
                state.store(writer, "TerraScope intrusion detection");
            }
        } catch (IOException e) {
            LOG.log(Level.WARNING, "IDS settings could not be saved", e);
        }
    }
}
