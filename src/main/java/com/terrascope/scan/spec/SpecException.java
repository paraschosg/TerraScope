package com.terrascope.scan.spec;

/**
 * A target or port specification cannot be used. The message says what is wrong in words for the
 * user, the advice what to type instead; the scan service turns this into an
 * {@code InvalidSpecException} of the right field.
 */
public final class SpecException extends RuntimeException {

    private final String advice;
    private final String token;
    private final int position;

    public SpecException(String message, String advice) {
        this(message, advice, null, -1);
    }

    public SpecException(String message, String advice, String token, int position) {
        super(message);
        this.advice = advice == null ? "" : advice;
        this.token = token;
        this.position = position;
    }

    /** One sentence telling the user what to do; may be empty. */
    public String advice() {
        return advice;
    }

    /** The offending part exactly as typed, or null when the problem concerns the whole specification. */
    public String token() {
        return token;
    }

    /** 0-based position of the token within the trimmed specification; -1 when unknown. */
    public int position() {
        return position;
    }

    /** The same problem, placed at the token it was found in. */
    SpecException at(String typedToken, int typedPosition) {
        SpecException placed = new SpecException(getMessage(), advice, typedToken, typedPosition);
        placed.setStackTrace(getStackTrace());
        return placed;
    }
}
