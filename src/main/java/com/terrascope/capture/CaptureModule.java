package com.terrascope.capture;

import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.service.AccountService;
import com.terrascope.service.CaptureService;
import com.terrascope.service.SettingsService;

/** Packet capture, dissection, filtering and statistics. */
public final class CaptureModule implements AutoCloseable {

    private CaptureModule() {
    }

    public static CaptureModule create(AppPaths paths, EventBus events, AccountService accounts,
                                       SettingsService settings) {
        throw new UnsupportedOperationException("The capture module is not built yet");
    }

    public CaptureService captures() {
        throw new UnsupportedOperationException();
    }

    /**
     * Closes every open session and returns when driver handles are released and working files
     * deleted. Idempotent.
     */
    @Override
    public void close() {
    }
}
