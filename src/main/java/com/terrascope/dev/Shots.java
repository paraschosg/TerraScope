package com.terrascope.dev;

import javafx.scene.Node;

import java.lang.reflect.Method;
import java.lang.reflect.Modifier;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Supplier;

/**
 * The one registry of snapshot shots. Built-in shots ({@link BuiltInShots}) are always there;
 * every screen package adds its own without touching the harness, by this convention:
 *
 * <pre>
 *   package com.terrascope.ui.scan;
 *
 *   public final class ScreenShots {
 *       public static void register() {
 *           Shots.register("scanner-empty", 1440, 900, c -&gt; c.shell(ViewIds.SCANNER).node());
 *       }
 *   }
 * </pre>
 *
 * A class named {@code ScreenShots} with a {@code public static void register()} is looked up in
 * each package of {@link #PACKAGES}; a package without one is skipped. Names are unique; the
 * convention is {@code <screen>-<state>}. Thread-safe.
 */
public final class Shots {

    /** Packages searched for a {@code ScreenShots} class. */
    public static final List<String> PACKAGES = List.of(
            "com.terrascope.ui.auth",
            "com.terrascope.ui.dashboard",
            "com.terrascope.ui.scan",
            "com.terrascope.ui.capture",
            "com.terrascope.ui.ids",
            "com.terrascope.ui.topology",
            "com.terrascope.ui.nearby",
            "com.terrascope.ui.web",
            "com.terrascope.ui.system",
            "com.terrascope.ui.processes",
            "com.terrascope.ui.terminal",
            "com.terrascope.ui.history",
            "com.terrascope.ui.account",
            "com.terrascope.fx3d");

    /** The class name looked up in each package. */
    public static final String REGISTRY_CLASS = "ScreenShots";

    /** A registered shot. */
    public record Entry(String name, int width, int height, Shot shot, String origin) {
    }

    private static final Map<String, Entry> ENTRIES = new LinkedHashMap<>();
    private static final List<String> PROBLEMS = new ArrayList<>();
    private static boolean loaded;
    private static String registering = "built-in";

    private Shots() {
    }

    /** A shot whose node needs nothing but the JavaFX thread. */
    public static void register(String name, int width, int height, Supplier<? extends Node> node) {
        Objects.requireNonNull(node);
        register(name, width, height, context -> node.get());
    }

    /** A shot that may use the {@link ShotContext} and a {@code prepare} step. */
    public static synchronized void register(String name, int width, int height, Shot shot) {
        Objects.requireNonNull(name);
        Objects.requireNonNull(shot);
        if (!name.matches("[a-z0-9][a-z0-9-]*")) {
            throw new IllegalArgumentException("Shot names are lower case words joined by '-': " + name);
        }
        if (width < 16 || height < 16) {
            throw new IllegalArgumentException("Shot " + name + " is too small: " + width + " x " + height);
        }
        Entry previous = ENTRIES.putIfAbsent(name, new Entry(name, width, height, shot, registering));
        if (previous != null) {
            throw new IllegalArgumentException("Shot " + name + " is registered twice (" + previous.origin()
                    + ", " + registering + ")");
        }
    }

    /** Every shot, built-in first, then the packages in the order of {@link #PACKAGES}. */
    public static synchronized List<Entry> all() {
        load();
        return List.copyOf(ENTRIES.values());
    }

    /**
     * Shots matching {@code pattern}: {@code all}; an exact name; or a group, meaning every shot
     * whose name starts with {@code pattern-} ({@code kit} selects {@code kit-buttons}, ...).
     */
    public static synchronized List<Entry> select(String pattern) {
        load();
        if (pattern.equals("all")) {
            return all();
        }
        Entry exact = ENTRIES.get(pattern);
        if (exact != null) {
            return List.of(exact);
        }
        return ENTRIES.values().stream().filter(e -> e.name().startsWith(pattern + "-")).toList();
    }

    /** Registries that exist but could not be loaded, in words. */
    public static synchronized List<String> problems() {
        load();
        return List.copyOf(PROBLEMS);
    }

    private static void load() {
        if (loaded) {
            return;
        }
        loaded = true;
        registering = "built-in";
        BuiltInShots.register();
        for (String pkg : PACKAGES) {
            String className = pkg + "." + REGISTRY_CLASS;
            Class<?> type;
            try {
                type = Class.forName(className);
            } catch (ClassNotFoundException absent) {
                continue;
            }
            registering = className;
            try {
                Method method = type.getMethod("register");
                if (!Modifier.isStatic(method.getModifiers())) {
                    PROBLEMS.add(className + ".register() must be static");
                    continue;
                }
                method.invoke(null);
            } catch (ReflectiveOperationException | RuntimeException | LinkageError e) {
                Throwable cause = e.getCause() != null ? e.getCause() : e;
                PROBLEMS.add(className + ".register() failed: " + cause);
            }
        }
        registering = "late";
    }
}
