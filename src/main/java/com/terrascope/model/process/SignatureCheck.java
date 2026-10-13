package com.terrascope.model.process;

import java.util.Objects;

/**
 * Whether an executable carries a valid digital signature, and whose.
 *
 * @param status  the verdict
 * @param signer  the signing certificate's subject name, e.g. "Microsoft Windows"; empty when unsigned
 */
public record SignatureCheck(Status status, String signer) {

    public enum Status {
        /** Signed, and the signature is valid and trusted. */
        VALID,
        /** No signature at all. */
        NOT_SIGNED,
        /** Signed, but the file was changed after signing or the certificate is not trusted. */
        INVALID,
        /** Windows could not tell (file not readable, catalog not reachable). */
        UNKNOWN
    }

    public SignatureCheck {
        Objects.requireNonNull(status, "status");
        signer = Objects.requireNonNullElse(signer, "");
    }

    /** "Signed by Microsoft Windows", "Not signed", … */
    public String text() {
        return switch (status) {
            case VALID -> signer.isEmpty() ? "Signed (valid)" : "Signed by " + signer;
            case NOT_SIGNED -> "Not signed";
            case INVALID -> "Signature not valid" + (signer.isEmpty() ? "" : " (claims " + signer + ")");
            case UNKNOWN -> "Could not be checked";
        };
    }
}
