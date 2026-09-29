package com.terrascope.data;

import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.service.AccountService;
import com.terrascope.service.HistoryService;
import com.terrascope.service.InsightsService;
import com.terrascope.service.InventoryService;
import com.terrascope.service.SettingsService;

/**
 * Accounts and storage: the database, the account, settings, history, inventory and insights
 * services, and the recorder that stores what the bus announces.
 */
public final class DataModule implements AutoCloseable {

    private DataModule() {
    }

    /**
     * Opens and migrates the database and starts the recorder.
     *
     * @throws java.io.UncheckedIOException when the database cannot be opened
     */
    public static DataModule create(AppPaths paths, EventBus events) {
        throw new UnsupportedOperationException("The data module is not built yet");
    }

    public AccountService accounts() {
        throw new UnsupportedOperationException();
    }

    public SettingsService settings() {
        throw new UnsupportedOperationException();
    }

    public HistoryService history() {
        throw new UnsupportedOperationException();
    }

    public InventoryService inventory() {
        throw new UnsupportedOperationException();
    }

    public InsightsService insights() {
        throw new UnsupportedOperationException();
    }

    /**
     * Waits for the bus to deliver what is queued, stores it, stops the recorder and closes the
     * database. Idempotent.
     */
    @Override
    public void close() {
    }
}
