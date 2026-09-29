package com.terrascope.model.insights;

import java.time.Instant;

/**
 * One line of the account's activity log.
 *
 * @param title       e.g. "Scanned 192.168.1.0/24"
 * @param detail      e.g. "14 hosts up, 37 open ports"; may be empty
 * @param referenceId id of the scan or capture record this entry points to, or null
 */
public record ActivityEntry(long id, Instant at, ActivityKind kind, String title, String detail, Long referenceId) {
}
