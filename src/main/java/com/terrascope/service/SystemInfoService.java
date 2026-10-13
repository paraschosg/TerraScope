package com.terrascope.service;

import com.terrascope.model.system.SystemLoad;
import com.terrascope.model.system.SystemReport;

import java.time.Instant;

/**
 * What this computer is: operating system, hardware, storage, network adapters, security state and
 * the runtime TerraScope runs on. Read-only: it only reads what Windows reports about the local
 * machine and sends nothing on the network. Nothing it returns is stored.
 *
 * <p>Thread-safe. Every method may block and belongs off the JavaFX thread.
 */
public interface SystemInfoService {

    /**
     * Reads the full report. Takes a few seconds (Windows Management Instrumentation is slow to
     * start). When part of it cannot be read the report says so in
     * {@link SystemReport#limitation()} rather than failing.
     *
     * @throws SystemInfoException  when nothing at all could be read
     * @throws InterruptedException when the waiting thread is interrupted
     */
    SystemReport report() throws SystemInfoException, InterruptedException;

    /** Processor and memory load now. Fast (well under 100 ms); never throws. */
    SystemLoad load();

    /** A service for a context without system information: every report fails. */
    static SystemInfoService absent() {
        return new SystemInfoService() {
            @Override
            public SystemReport report() throws SystemInfoException {
                throw new SystemInfoException("System information is not part of this setup.",
                        "Restart TerraScope.");
            }

            @Override
            public SystemLoad load() {
                return new SystemLoad(Instant.now(), -1, 0, 0);
            }
        };
    }
}
