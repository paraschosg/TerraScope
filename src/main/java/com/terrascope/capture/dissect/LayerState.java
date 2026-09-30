package com.terrascope.capture.dissect;

/** How much of a layer could be decoded. */
public enum LayerState {
    /** Everything the layer announces is there. */
    COMPLETE,
    /** A message carried by TCP goes on in a later segment; normal, not a defect. */
    CONTINUES,
    /** The captured bytes end inside the layer. */
    CUT,
    /** A value contradicts the protocol, e.g. a header length below the minimum. */
    INVALID;

    /** True for the states the packet detail shows as malformed. */
    public boolean malformed() {
        return this == CUT || this == INVALID;
    }
}
