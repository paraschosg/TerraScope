package com.terrascope.ui.kit;

import com.terrascope.service.TerraScopeException;

import java.util.concurrent.CompletionException;
import java.util.concurrent.ExecutionException;

/**
 * A failure in words for the user: what happened, what to do, and a technical detail for "Copy
 * details". Service exceptions ({@link TerraScopeException}) already carry the words; anything
 * else is a bug and reads the same calm way everywhere.
 *
 * @param message what happened, one sentence
 * @param advice  what to do; may be empty
 * @param detail  exception type and message chain; empty for service exceptions
 */
public record Problem(String message, String advice, String detail) {

    public static final String UNEXPECTED_MESSAGE = "TerraScope ran into a problem it did not expect.";
    public static final String UNEXPECTED_ADVICE = "Try again. If it keeps happening, restart TerraScope.";

    public Problem {
        message = message == null || message.isBlank() ? UNEXPECTED_MESSAGE : message;
        advice = advice == null ? "" : advice;
        detail = detail == null ? "" : detail;
    }

    /** True when the cause was not a service exception (a bug or an environment failure). */
    public boolean unexpected() {
        return !detail.isEmpty();
    }

    public static Problem of(Throwable failure) {
        Throwable cause = unwrap(failure);
        if (cause instanceof TerraScopeException known) {
            return new Problem(known.getMessage(), known.advice(), "");
        }
        return new Problem(UNEXPECTED_MESSAGE, UNEXPECTED_ADVICE, describe(cause));
    }

    /** Strips the wrappers that executors and futures add. */
    public static Throwable unwrap(Throwable failure) {
        Throwable current = failure;
        while ((current instanceof ExecutionException || current instanceof CompletionException
                || current instanceof java.lang.reflect.InvocationTargetException) && current.getCause() != null) {
            current = current.getCause();
        }
        return current;
    }

    /** "IllegalStateException: x <- IOException: y", at most five links. */
    public static String describe(Throwable failure) {
        StringBuilder out = new StringBuilder();
        Throwable current = failure;
        for (int i = 0; current != null && i < 5; i++, current = current.getCause()) {
            if (i > 0) {
                out.append(" ← ");
            }
            out.append(current.getClass().getSimpleName());
            if (current.getMessage() != null && !current.getMessage().isBlank()) {
                out.append(": ").append(current.getMessage());
            }
        }
        return out.toString();
    }
}
