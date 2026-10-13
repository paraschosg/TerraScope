package com.terrascope.processes;

/** Takes one reading of every counter. Used by one sampler thread at a time. */
interface Probe extends AutoCloseable {

    /** @throws IllegalStateException when the process list cannot be read at all */
    RawSample read();

    /** The executable's version resource; {@link RawSample.Image#UNKNOWN} when not readable. */
    RawSample.Image image(long pid);

    @Override
    void close();
}
