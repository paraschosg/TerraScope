package com.terrascope.data;

import java.sql.Connection;
import java.sql.SQLException;

/** The stores of what an account records. */
public record Records(
        ScanStore scans,
        DeviceStore devices,
        CaptureStore captures,
        ActivityStore activity,
        UsageStore usage,
        TerminalStore terminals,
        WifiStore wifi,
        WebReviewStore webReviews) {

    /**
     * Removes scans, devices, capture summaries, Wi-Fi surveys, web reviews, activity, usage,
     * terminal sessions and command text of the account. The account and its settings stay.
     */
    public void deleteAll(Connection connection, long userId) throws SQLException {
        devices.deleteAll(connection, userId);
        scans.deleteAll(connection, userId);
        captures.deleteAll(connection, userId);
        activity.deleteAll(connection, userId);
        usage.deleteAll(connection, userId);
        terminals.deleteAll(connection, userId);
        wifi.deleteAll(connection, userId);
        webReviews.deleteAll(connection, userId);
    }
}
