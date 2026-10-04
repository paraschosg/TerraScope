package com.terrascope.data;

import com.terrascope.core.EventBus;
import com.terrascope.core.Events.RecordKind;
import com.terrascope.core.Events.RecordsChanged;
import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.insights.ActivityKind;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;
import com.terrascope.service.AccountService;
import com.terrascope.service.HistoryService;

import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;

/**
 * The history of the signed-in account, read from the database.
 *
 * <p>Deleting a scan or a capture also removes its line from the activity log, which names its
 * targets or its adapter; a "new device" line stays and loses its pointer to the scan. When
 * lines were removed, {@code RecordsChanged(ACTIVITY)} is published as well.
 *
 * <p>Every method throws {@link StorageException} when the database cannot be read or written.
 */
final class StoredHistoryService implements HistoryService {

    /** What a deletion removed. */
    private record Removed(boolean record, boolean activity) {
    }

    private final Database database;
    private final EventBus events;
    private final AccountService accounts;
    private final Records records;

    StoredHistoryService(Database database, EventBus events, AccountService accounts, Records records) {
        this.database = database;
        this.events = events;
        this.accounts = accounts;
        this.records = records;
    }

    @Override
    public List<ScanRecord> scans(String query, int limit, int offset) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return List.of();
        }
        return List.copyOf(database.read(connection ->
                records.scans().list(connection, user.getAsLong(), query, limit, offset)));
    }

    @Override
    public Optional<ScanResult> scan(long scanId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> records.scans().result(connection, user.getAsLong(), scanId));
    }

    @Override
    public Optional<ScanRecord> scanByJobId(String jobId) {
        OptionalLong user = signedIn();
        if (user.isEmpty() || jobId == null) {
            return Optional.empty();
        }
        return database.read(connection -> records.scans().recordOfJob(connection, user.getAsLong(), jobId));
    }

    @Override
    public Optional<ScanRecord> previousOf(long scanId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> records.scans().previousOf(connection, user.getAsLong(), scanId));
    }

    @Override
    public Optional<ScanDiff> diff(long olderScanId, long newerScanId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> {
            Optional<ScanResult> older = records.scans().result(connection, user.getAsLong(), olderScanId);
            Optional<ScanResult> newer = records.scans().result(connection, user.getAsLong(), newerScanId);
            if (older.isEmpty() || newer.isEmpty()) {
                return Optional.empty();
            }
            return Optional.of(ScanComparison.between(olderScanId, older.get(), newerScanId, newer.get()));
        });
    }

    @Override
    public void deleteScan(long scanId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return;
        }
        long userId = user.getAsLong();
        announce(RecordKind.SCANS, database.write(connection -> {
            if (!records.scans().delete(connection, userId, scanId)) {
                return new Removed(false, false);
            }
            records.activity().clearReference(connection, userId, ActivityKind.NEW_DEVICE, scanId);
            return new Removed(true,
                    records.activity().deleteReferring(connection, userId, ActivityKind.SCAN, scanId) > 0);
        }));
    }

    @Override
    public List<CaptureRecord> captures(int limit, int offset) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return List.of();
        }
        return List.copyOf(database.read(connection ->
                records.captures().list(connection, user.getAsLong(), limit, offset)));
    }

    @Override
    public Optional<CaptureRecord> capture(long captureId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return Optional.empty();
        }
        return database.read(connection -> records.captures().byId(connection, user.getAsLong(), captureId));
    }

    @Override
    public void deleteCapture(long captureId) {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return;
        }
        long userId = user.getAsLong();
        announce(RecordKind.CAPTURES, database.write(connection -> {
            if (!records.captures().delete(connection, userId, captureId)) {
                return new Removed(false, false);
            }
            return new Removed(true,
                    records.activity().deleteReferring(connection, userId, ActivityKind.CAPTURE, captureId) > 0);
        }));
    }

    @Override
    public long countScans() {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return 0;
        }
        return database.read(connection -> records.scans().count(connection, user.getAsLong()));
    }

    @Override
    public long countCaptures() {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return 0;
        }
        return database.read(connection -> records.captures().count(connection, user.getAsLong()));
    }

    @Override
    public long countWifiSurveys() {
        OptionalLong user = signedIn();
        if (user.isEmpty()) {
            return 0;
        }
        return database.read(connection -> records.wifi().countSince(connection, user.getAsLong(),
                java.time.Instant.EPOCH));
    }

    private void announce(RecordKind kind, Removed removed) {
        if (removed.record()) {
            events.publish(new RecordsChanged(kind));
        }
        if (removed.activity()) {
            events.publish(new RecordsChanged(RecordKind.ACTIVITY));
        }
    }

    private OptionalLong signedIn() {
        return SignedInAccount.id(accounts);
    }
}
