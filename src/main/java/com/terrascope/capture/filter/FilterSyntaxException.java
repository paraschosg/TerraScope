package com.terrascope.capture.filter;

import com.terrascope.model.capture.FilterProblem;

/** A display filter that cannot be used, with the position of the problem. */
public final class FilterSyntaxException extends Exception {

    private final transient FilterProblem problem;

    FilterSyntaxException(String message, int position) {
        super(message);
        this.problem = new FilterProblem(message, position);
    }

    public FilterProblem problem() {
        return problem;
    }
}
