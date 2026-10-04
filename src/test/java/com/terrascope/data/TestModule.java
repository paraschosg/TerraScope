package com.terrascope.data;

import com.terrascope.auth.PasswordHasher;
import com.terrascope.core.AppPaths;
import com.terrascope.core.EventBus;
import com.terrascope.core.Events.AppEvent;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.core.Events.ScanFinished;
import com.terrascope.core.Events.ScanStarted;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.model.account.Session;
import com.terrascope.model.account.UserAccount;
import com.terrascope.model.account.UserSettings;
import com.terrascope.service.AccountException;
import com.terrascope.service.AccountService;
import com.terrascope.service.HistoryService;
import com.terrascope.service.InsightsService;
import com.terrascope.service.InventoryService;
import com.terrascope.service.SettingsService;

import java.nio.file.Path;
import java.sql.Connection;
import java.sql.DriverManager;
import java.sql.PreparedStatement;
import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.time.ZoneId;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

import static org.junit.jupiter.api.Assertions.assertTrue;

/**
 * The data module as the app wires it, on a database in a temporary folder, with a real bus, a
 * clock the test sets and passwords that are cheap to hash. Remembers every event that went
 * over the bus.
 */
public final class TestModule implements AutoCloseable {

    /** A Tuesday morning; 10:00 in {@link #ZONE}. */
    public static final Instant START = Instant.parse("2026-09-29T08:00:00Z");
    public static final ZoneId ZONE = ZoneId.of("Europe/Berlin");
    public static final String PASSWORD = "correct horse 42";

    private static final PasswordHasher.Cost CHEAP = new PasswordHasher.Cost(64, 1, 1);

    private final AppPaths paths;
    private final MutableClock clock;
    private final EventBus events = new EventBus();
    private final List<AppEvent> seen = new CopyOnWriteArrayList<>();
    private final DataModule module;

    private TestModule(Path home, MutableClock clock) {
        this.paths = new AppPaths(home);
        this.clock = clock;
        this.events.subscribe(AppEvent.class, seen::add);
        this.module = DataModule.create(paths, events, clock, CHEAP);
    }

    public static TestModule open(Path home) {
        return open(home, new MutableClock(START, ZONE));
    }

    public static TestModule open(Path home, MutableClock clock) {
        return new TestModule(home, clock);
    }

    public static char[] password() {
        return PASSWORD.toCharArray();
    }

    public DataModule module() {
        return module;
    }

    public AccountService accounts() {
        return module.accounts();
    }

    public SettingsService settings() {
        return module.settings();
    }

    public HistoryService history() {
        return module.history();
    }

    public InventoryService inventory() {
        return module.inventory();
    }

    public InsightsService insights() {
        return module.insights();
    }

    public EventBus events() {
        return events;
    }

    public MutableClock clock() {
        return clock;
    }

    public UserAccount register(String username) throws AccountException {
        return module.accounts().register(username, "", password());
    }

    /**
     * Signs in and waits until the recorder has stored the sign-in. Without the wait a settings
     * change made right after it can reach the database first, and the sign-in is then judged by
     * the changed settings.
     */
    public Session signIn(String username) throws AccountException {
        Session session = module.accounts().signIn(username, password());
        settle();
        return session;
    }

    public Session registerAndSignIn(String username) throws AccountException {
        register(username);
        return signIn(username);
    }

    /** Changes the settings of the signed-in account. */
    public void change(UnaryOperator<UserSettings.Builder> change) throws AccountException {
        module.settings().update(change.apply(module.settings().current().toBuilder()).build());
    }

    /** Publishes the events in order and waits until they are stored and answered. */
    public void publish(AppEvent... published) {
        for (AppEvent event : published) {
            events.publish(event);
        }
        settle();
    }

    /** Publishes the start and the end of a scan and waits until it is stored. */
    public void scanned(ScanResult result) {
        publish(new ScanStarted(result.jobId(), result.request(), result.startedAt()),
                new ScanFinished(result.jobId(), result));
    }

    /** The id of the signed-in account. */
    public long userId() {
        return module.accounts().current().orElseThrow().user().id();
    }

    /** Waits until what was published so far is delivered, stored and announced. Never sleeps. */
    public void settle() {
        assertTrue(module.settle(), "the bus did not deliver in time");
    }

    /** Every event that went over the bus since the last {@link #forgetEvents()}, in order. */
    public List<AppEvent> seen() {
        return List.copyOf(seen);
    }

    public <T extends AppEvent> List<T> seen(Class<T> type) {
        return seen.stream().filter(type::isInstance).map(type::cast).toList();
    }

    public List<RecordKind> changedKinds() {
        return seen(RecordsChanged.class).stream().map(RecordsChanged::kind).toList();
    }

    public void forgetEvents() {
        settle();
        seen.clear();
    }

    /** Rows of a table that belong to the account, read from the file behind the services' back. */
    public long rows(String table, long userId) {
        return number("SELECT COUNT(*) FROM " + table + " WHERE user_id = ?", userId);
    }

    /** The single number a query returns, read from the file behind the services' back. */
    public long number(String sql, Object... arguments) {
        return column(sql, arguments).stream().findFirst().map(Long::parseLong).orElseThrow();
    }

    /** The first column of every row a query returns, as text. */
    public List<String> column(String sql, Object... arguments) {
        String url = "jdbc:sqlite:" + paths.database().toString().replace('\\', '/');
        try (Connection connection = DriverManager.getConnection(url);
             PreparedStatement select = connection.prepareStatement(sql)) {
            for (int i = 0; i < arguments.length; i++) {
                select.setObject(i + 1, arguments[i]);
            }
            List<String> values = new ArrayList<>();
            try (ResultSet rows = select.executeQuery()) {
                while (rows.next()) {
                    values.add(rows.getString(1));
                }
            }
            return values;
        } catch (SQLException e) {
            throw new AssertionError("Cannot query the test database: " + sql, e);
        }
    }

    @Override
    public void close() {
        module.close();
        events.close();
    }
}
