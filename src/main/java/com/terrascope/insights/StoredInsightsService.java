package com.terrascope.insights;

import com.terrascope.data.CaptureStore;
import com.terrascope.data.Database;
import com.terrascope.data.Records;
import com.terrascope.data.SignedInAccount;
import com.terrascope.data.StorageException;
import com.terrascope.data.TerminalStore;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.capture.CaptureSummary;
import com.terrascope.model.insights.ActivityEntry;
import com.terrascope.model.insights.DailyActivity;
import com.terrascope.model.insights.InsightsSummary;
import com.terrascope.model.insights.Period;
import com.terrascope.model.insights.Totals;
import com.terrascope.model.inventory.Device;
import com.terrascope.model.scan.Finding;
import com.terrascope.service.AccountService;
import com.terrascope.service.InsightsService;

import java.sql.Connection;
import java.sql.SQLException;
import java.time.Clock;
import java.time.Instant;
import java.time.LocalDate;
import java.util.Comparator;
import java.util.List;
import java.util.OptionalLong;

/**
 * What the signed-in account has learned, computed from its records when asked.
 *
 * <p><b>Periods are whole days</b> in the time zone of the clock: "last 7 days" is today and the
 * six days before it, from midnight. The daily activity therefore has exactly 7 or 30 entries
 * and adds up to the totals. For "all time" the activity starts with the day of the first scan,
 * capture or terminal session and is empty when there is none.
 *
 * <p>What is counted is what is stored: a scan that was not recorded because the account had
 * switched that off does not show up here either. For "all time" no port is newly open, because
 * no device was seen before the period.
 *
 * <p>One call reads one snapshot of the database. Every method throws {@link StorageException}
 * when the database cannot be read.
 */
public final class StoredInsightsService implements InsightsService {

    /** Length of the lists that are limited to "about ten". */
    static final int LISTED = 10;

    private final Database database;
    private final AccountService accounts;
    private final Records records;
    private final Clock clock;

    public StoredInsightsService(Database database, AccountService accounts, Records records, Clock clock) {
        this.database = database;
        this.accounts = accounts;
        this.records = records;
        this.clock = clock;
    }

    @Override
    public InsightsSummary summary(Period period) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return InsightsSummary.empty(period);
        }
        LocalDate today = LocalDate.now(clock);
        return database.read(connection -> summary(connection, user.getAsLong(), period, today));
    }

    @Override
    public List<ActivityEntry> recentActivity(int limit) {
        OptionalLong user = SignedInAccount.id(accounts);
        if (user.isEmpty()) {
            return List.of();
        }
        return List.copyOf(database.read(connection ->
                records.activity().recent(connection, user.getAsLong(), limit)));
    }

    private InsightsSummary summary(Connection connection, long userId, Period period, LocalDate today)
            throws SQLException {
        boolean allTime = period.length() == null;
        LocalDate firstDay = allTime ? null : today.minusDays(period.length().toDays() - 1);
        Instant since = allTime ? Instant.MIN : firstDay.atStartOfDay(clock.getZone()).toInstant();

        List<Instant> scans = records.scans().startTimes(connection, userId, since);
        List<Finding> findings = records.scans().findings(connection, userId, since);
        List<Device> devices = records.devices().seenSince(connection, userId, since);
        List<Device> newDevices = devices.stream()
                .filter(device -> !device.firstSeen().isBefore(since))
                .sorted(Comparator.comparing(Device::firstSeen).reversed())
                .toList();
        List<CaptureSummary> captures = records.captures().startedSince(connection, userId, since).stream()
                .map(CaptureRecord::summary)
                .toList();
        CaptureStore.Volume captured = records.captures().volumeSince(connection, userId, since);
        List<TerminalStore.Session> terminals = records.terminals().openedSince(connection, userId, since);

        Totals totals = new Totals(
                scans.size(),
                devices.size(),
                newDevices.size(),
                devices.stream().mapToLong(device -> device.openPorts().size()).sum(),
                allTime ? 0 : records.devices().newlyOpenPorts(connection, userId, since),
                findings.size(),
                captured.sessions(),
                captured.packets(),
                captured.bytes(),
                terminals.size(),
                terminals.stream().mapToLong(TerminalStore.Session::commandCount).sum(),
                records.wifi().countSince(connection, userId, since),
                records.wifi().networksSince(connection, userId, since));

        List<Instant> captureStarts = captures.stream().map(CaptureSummary::startedAt).toList();
        List<Instant> terminalStarts = terminals.stream().map(TerminalStore.Session::openedAt).toList();
        List<DailyActivity> activity = new ActivityCalendar(clock.getZone())
                .days(firstDay, today, scans, captureStarts, terminalStarts);

        return new InsightsSummary(
                period,
                totals,
                activity,
                TrafficMix.byFamily(captures),
                TrafficMix.topTalkers(captures, LISTED),
                records.scans().topServices(connection, userId, since, LISTED),
                records.scans().topPorts(connection, userId, since, LISTED),
                newDevices.stream().limit(LISTED).toList(),
                findings.stream().limit(LISTED).toList(),
                records.usage().since(connection, userId, since).stream().limit(LISTED).toList());
    }
}
