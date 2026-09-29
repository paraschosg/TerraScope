package com.terrascope.model.capture;

/**
 * Why a filter expression cannot be used.
 *
 * @param position 0-based character position of the problem; -1 when unknown
 */
public record FilterProblem(String message, int position) {
}
