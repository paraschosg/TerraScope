package com.terrascope.service;

import com.terrascope.model.Availability;
import com.terrascope.model.process.ProcessDetails;
import com.terrascope.model.process.ProcessSnapshot;
import com.terrascope.model.process.SignatureCheck;

import java.time.Instant;

/**
 * The processes running on this computer and how busy it is, sampled about once a second, with an
 * analysis of what stands out. Reads what Windows reports about the local machine; nothing is sent
 * on the network and nothing is stored. The one thing it changes is {@link #end}, which the user
 * confirms first.
 *
 * <p>Thread-safe. Every method may block and belongs off the JavaFX thread.
 */
public interface ProcessService {

    /** The interval between snapshots. */
    java.time.Duration INTERVAL = java.time.Duration.ofSeconds(1);

    /** Whether processes can be read on this computer. */
    Availability availability();

    /**
     * Starts sampling. The listener receives a snapshot about every {@link #INTERVAL} on a background
     * thread, the first one after one interval (rates need two readings), until the monitor is
     * closed. Findings about trends (memory that keeps growing, sustained load) need some minutes
     * of observation and appear once seen.
     *
     * @throws ProcessException when processes cannot be read at all
     */
    Monitor monitor(Listener listener) throws ProcessException;

    /** The executable's version resource and the process's network sockets. */
    ProcessDetails details(long pid, Instant started) throws ProcessException;

    /**
     * Checks the executable's digital signature (Authenticode). Takes a moment.
     *
     * @throws InterruptedException when the waiting thread is interrupted
     */
    SignatureCheck signature(String path) throws ProcessException, InterruptedException;

    /**
     * Ends the process at once (like "End task"); unsaved work in it is lost. Refuses Windows' own
     * critical processes and TerraScope itself, and a process id that now belongs to another process.
     *
     * @param started the start time the user saw, so a reused process id is never ended by mistake
     */
    void end(long pid, Instant started) throws ProcessException;

    /** Opens File Explorer with the executable selected. */
    void showInExplorer(String path) throws ProcessException;

    /** Receives snapshots on a background thread. */
    interface Listener {
        void snapshot(ProcessSnapshot snapshot);

        /** Sampling failed and stopped. */
        default void failed(ProcessException problem) {
        }
    }

    /** A running sampler; closing it stops sampling (closing twice is harmless). */
    interface Monitor extends AutoCloseable {
        @Override
        void close();
    }

    /** A service for a context without process monitoring. */
    static ProcessService absent() {
        return new ProcessService() {
            private static final Availability NONE = Availability.missing("Processes are not part of this setup",
                    "TerraScope was started without process monitoring.", "Restart TerraScope.");

            private ProcessException none() {
                return new ProcessException(ProcessException.Kind.NOT_AVAILABLE, NONE.reason(), NONE.advice());
            }

            @Override
            public Availability availability() {
                return NONE;
            }

            @Override
            public Monitor monitor(Listener listener) throws ProcessException {
                throw none();
            }

            @Override
            public ProcessDetails details(long pid, Instant started) throws ProcessException {
                throw none();
            }

            @Override
            public SignatureCheck signature(String path) throws ProcessException {
                throw none();
            }

            @Override
            public void end(long pid, Instant started) throws ProcessException {
                throw none();
            }

            @Override
            public void showInExplorer(String path) throws ProcessException {
                throw none();
            }
        };
    }
}
