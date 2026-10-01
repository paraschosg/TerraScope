package com.terrascope.capture.filter;

import com.terrascope.model.capture.FilterProblem;

import java.util.Optional;

/**
 * A compiled display filter. Immutable and thread-safe; {@link #matches} may run on many threads
 * at once, each with its own {@link FilterSubject}.
 */
public final class DisplayFilter {

    /** The blank filter: every packet. */
    public static final DisplayFilter ALL = new DisplayFilter("", null);

    private final String text;
    private final Condition condition;

    private DisplayFilter(String text, Condition condition) {
        this.text = text;
        this.condition = condition;
    }

    /**
     * Compiles filter text; blank text (or null) gives {@link #ALL}.
     *
     * @throws FilterSyntaxException with the problem and its position
     */
    public static DisplayFilter compile(String text) throws FilterSyntaxException {
        if (text == null || text.isBlank()) {
            return ALL;
        }
        return new DisplayFilter(text.strip(), Parser.parse(text));
    }

    /** The problem with the text; empty when it compiles. */
    public static Optional<FilterProblem> check(String text) {
        try {
            compile(text);
            return Optional.empty();
        } catch (FilterSyntaxException e) {
            return Optional.of(e.problem());
        }
    }

    /** The text as given, without surrounding white space; empty for {@link #ALL}. */
    public String text() {
        return text;
    }

    public boolean matchesAll() {
        return condition == null;
    }

    /** True when some packets must be decoded to evaluate the filter. */
    public boolean decodes() {
        return condition != null && condition.decodes();
    }

    public boolean matches(FilterSubject packet) {
        return condition == null || condition.test(packet);
    }

    @Override
    public String toString() {
        return text.isEmpty() ? "<all packets>" : text;
    }
}
