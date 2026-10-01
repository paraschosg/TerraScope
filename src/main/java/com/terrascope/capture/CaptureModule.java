package com.terrascope.capture;

import com.terrascope.capture.npcap.NpcapDriver;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.service.AccountService;
import com.terrascope.service.CaptureService;
import com.terrascope.service.SettingsService;

import java.time.Clock;

/** Packet capture, dissection, filtering and statistics. */
public final class CaptureModule implements AutoCloseable {

    private final CaptureEngine engine;

    private CaptureModule(CaptureEngine engine) {
        this.engine = engine;
    }

    /**
     * Builds the capture service over Npcap. Working files left behind by an earlier run are
     * deleted. The driver is only loaded when it is first used.
     */
    public static CaptureModule create(AppPaths paths, EventBus events, AccountService accounts,
                                       SettingsService settings) {
        return create(paths, events, accounts, settings, new NpcapDriver(), Clock.systemUTC());
    }

    /** The same over another driver and clock, for tests. */
    static CaptureModule create(AppPaths paths, EventBus events, AccountService accounts, SettingsService settings,
                                CaptureDriver driver, Clock clock) {
        return new CaptureModule(new CaptureEngine(paths, events, accounts, settings, driver, clock));
    }

    public CaptureService captures() {
        return engine;
    }

    /**
     * Closes every open session and returns when driver handles are released and working files
     * deleted. Idempotent.
     */
    @Override
    public void close() {
        engine.close();
    }
}
