package com.terrascope.processes;

import com.terrascope.model.process.NetConnection;

import java.io.IOException;
import java.util.List;

/** What the service asks of Windows outside sampling. Tests replace it. */
interface Host {

    /** @throws IllegalStateException when the list cannot be read */
    List<RawProcess> processes();

    List<NetConnection> sockets();

    RawSample.Image image(long pid);

    /**
     * Ends the process at once and waits a moment for it to go.
     *
     * @return false when Windows refused (access denied)
     */
    boolean terminate(long pid) throws InterruptedException;

    /** Opens File Explorer with the file selected. */
    void showInExplorer(String path) throws IOException;

    /** Runs the signature check; returns the script's JSON. */
    String signature(String path) throws IOException, InterruptedException;
}
