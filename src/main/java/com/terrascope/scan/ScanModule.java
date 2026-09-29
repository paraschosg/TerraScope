package com.terrascope.scan;

import com.terrascope.core.EventBus;
import com.terrascope.service.AccountService;
import com.terrascope.service.NetworkInfoService;
import com.terrascope.service.ScanService;
import com.terrascope.service.SettingsService;

/** The scan engines and what this computer knows about its network. */
public final class ScanModule implements AutoCloseable {

    private ScanModule() {
    }

    public static ScanModule create(EventBus events, AccountService accounts, SettingsService settings) {
        throw new UnsupportedOperationException("The scan module is not built yet");
    }

    public ScanService scans() {
        throw new UnsupportedOperationException();
    }

    public NetworkInfoService network() {
        throw new UnsupportedOperationException();
    }

    /** Cancels the running job, ends nmap and everything it started, stops resolver threads. Idempotent. */
    @Override
    public void close() {
    }
}
