package com.terrascope.service;

import com.terrascope.model.capture.CaptureRecord;
import com.terrascope.model.scan.ScanDiff;
import com.terrascope.model.scan.ScanRecord;
import com.terrascope.model.scan.ScanResult;

import java.util.List;
import java.util.Optional;

/**
 * Past scans and capture sessions of the current account. Thread-safe. Methods read storage and
 * belong off the JavaFX thread. Everything is empty while nobody is signed in.
 */
public interface HistoryService {

    /**
     * Newest first.
     *
     * @param query matches targets, host addresses, host names and service names; blank = all
     */
    List<ScanRecord> scans(String query, int limit, int offset);

    Optional<ScanResult> scan(long scanId);

    Optional<ScanRecord> scanByJobId(String jobId);

    /**
     * The most recent earlier scan of this account that finished COMPLETED and whose request has
     * the same engine, the same {@code scanPorts} and the same targets and ports specifications.
     * Two specifications are the same when their comma-separated parts, trimmed and lower-cased,
     * form the same set.
     */
    Optional<ScanRecord> previousOf(long scanId);

    /**
     * Differences from {@code olderScanId} to {@code newerScanId}; empty when either is unknown.
     * Hosts are matched by address: new hosts are up only in the newer scan, gone hosts up only in
     * the older one. Port changes cover hosts up in both and are empty unless both requests have
     * the same ports specification; only changes of state or of the service description are listed.
     */
    Optional<ScanDiff> diff(long olderScanId, long newerScanId);

    /**
     * Removes the scan from the history. Devices and their sightings stay; the sightings' scan id
     * becomes 0. Publishes {@code RecordsChanged(SCANS)}.
     */
    void deleteScan(long scanId);

    /** Newest first. */
    List<CaptureRecord> captures(int limit, int offset);

    Optional<CaptureRecord> capture(long captureId);

    /** Publishes {@code RecordsChanged(CAPTURES)}. */
    void deleteCapture(long captureId);

    /**
     * How many scans the current account has in its history, without loading them; 0 while
     * nobody is signed in. Reads storage: call off the JavaFX thread.
     */
    long countScans();

    /**
     * How many capture summaries the current account has, without loading them; 0 while nobody
     * is signed in. Reads storage: call off the JavaFX thread.
     */
    long countCaptures();

    /**
     * How many Wi-Fi surveys the current account has recorded; 0 while nobody is signed in.
     * Reads storage: call off the JavaFX thread.
     */
    default long countWifiSurveys() {
        return 0;
    }
}
