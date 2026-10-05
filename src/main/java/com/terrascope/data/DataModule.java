package com.terrascope.data;

import com.terrascope.auth.CurrentAccount;
import com.terrascope.auth.LocalAccountService;
import com.terrascope.auth.LocalSettingsService;
import com.terrascope.auth.LockoutPolicy;
import com.terrascope.auth.PasswordHasher;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.insights.StoredInsightsService;
import com.terrascope.service.AccountService;
import com.terrascope.service.HistoryService;
import com.terrascope.service.InsightsService;
import com.terrascope.service.InventoryService;
import com.terrascope.service.SettingsService;

import java.security.SecureRandom;
import java.time.Clock;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Accounts and storage: the database, the account, settings, history, inventory and insights
 * services, and the recorder that stores what the bus announces.
 */
public final class DataModule implements AutoCloseable {

    private static final Duration DELIVERY_TIMEOUT = Duration.ofSeconds(2);

    private final EventBus events;
    private final Database database;
    private final Recorder recorder;
    private final AccountService accounts;
    private final SettingsService settings;
    private final HistoryService history;
    private final InventoryService inventory;
    private final InsightsService insights;
    private final AtomicBoolean closed = new AtomicBoolean();

    private DataModule(AppPaths paths, EventBus events, Clock clock, PasswordHasher hasher) {
        this.events = events;
        this.database = Database.open(paths.database(), clock);

        RecordJson json = new RecordJson();
        UserStore users = new UserStore();
        SettingsStore settingsStore = new SettingsStore();
        Records records = new Records(new ScanStore(json), new DeviceStore(clock), new CaptureStore(json),
                new ActivityStore(), new UsageStore(), new TerminalStore(), new WifiStore(), new WebReviewStore());
        CurrentAccount current = new CurrentAccount(events);

        this.accounts = new LocalAccountService(database, events, clock, hasher, LockoutPolicy.standard(), current,
                users, settingsStore, records, new DataExport(json, records));
        this.settings = new LocalSettingsService(database, events, clock, current, settingsStore,
                records.activity());
        this.history = new StoredHistoryService(database, events, accounts, records);
        this.inventory = new StoredInventoryService(database, events, accounts, records.devices());
        this.insights = new StoredInsightsService(database, accounts, records, clock);
        this.recorder = Recorder.start(database, events, settingsStore, records);
    }

    /**
     * Opens and migrates the database and starts the recorder.
     *
     * @throws java.io.UncheckedIOException when the database cannot be opened
     */
    public static DataModule create(AppPaths paths, EventBus events) {
        return create(paths, events, Clock.systemDefaultZone());
    }

    /**
     * Like {@link #create(AppPaths, EventBus)}, with the clock that says what time it is: for
     * lock-outs, periods, "new" devices and the time zone of days.
     *
     * @throws java.io.UncheckedIOException when the database cannot be opened
     */
    public static DataModule create(AppPaths paths, EventBus events, Clock clock) {
        return create(paths, events, clock, PasswordHasher.Cost.standard());
    }

    /** For tests, which cannot afford a quarter of a second per password. */
    static DataModule create(AppPaths paths, EventBus events, Clock clock, PasswordHasher.Cost cost) {
        return new DataModule(paths, events, clock, new PasswordHasher(cost, new SecureRandom()));
    }

    public AccountService accounts() {
        return accounts;
    }

    public SettingsService settings() {
        return settings;
    }

    public HistoryService history() {
        return history;
    }

    public InventoryService inventory() {
        return inventory;
    }

    public InsightsService insights() {
        return insights;
    }

    /**
     * Waits until what was published so far has been delivered, stored and announced in turn.
     * For tests, which must not sleep.
     *
     * @return false when the bus did not deliver in time
     */
    boolean settle() {
        boolean delivered = events.drain(DELIVERY_TIMEOUT);
        database.flush();
        return events.drain(DELIVERY_TIMEOUT) && delivered;
    }

    /**
     * Waits for the bus to deliver what is queued, stores it, stops the recorder and closes the
     * database. Idempotent.
     */
    @Override
    public void close() {
        if (!closed.compareAndSet(false, true)) {
            return;
        }
        events.drain(DELIVERY_TIMEOUT);
        recorder.close();
        database.close();
    }
}
