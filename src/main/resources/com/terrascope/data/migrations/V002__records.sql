-- What an account records. Every table carries user_id and every query filters by it.
-- Instants are nanoseconds since the epoch. Booleans are 0 or 1.
-- Port lists are TCP port numbers, ascending, separated by commas.

CREATE TABLE scans (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id      INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id       TEXT    NOT NULL,
    started_at   INTEGER NOT NULL,
    finished_at  INTEGER NOT NULL,
    targets      TEXT    NOT NULL,
    -- the specifications reduced to the sorted set of their parts: equal keys, same request
    targets_key  TEXT    NOT NULL,
    ports_key    TEXT    NOT NULL,
    scans_ports  INTEGER NOT NULL,
    profile_name TEXT    NOT NULL,
    engine       TEXT    NOT NULL,
    state        TEXT    NOT NULL,
    hosts_up     INTEGER NOT NULL,
    open_ports   INTEGER NOT NULL,
    findings     INTEGER NOT NULL,
    -- the complete ScanResult
    result_json  TEXT    NOT NULL,
    UNIQUE (user_id, job_id)
);

CREATE INDEX scans_newest_first ON scans (user_id, started_at DESC, id DESC);

-- Search index: the hosts of a scan.
CREATE TABLE scan_hosts (
    scan_id   INTEGER NOT NULL REFERENCES scans (id) ON DELETE CASCADE,
    user_id   INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    address   TEXT    NOT NULL,
    -- separated by spaces
    hostnames TEXT    NOT NULL,
    up        INTEGER NOT NULL
);

CREATE INDEX scan_hosts_of_scan ON scan_hosts (scan_id);
CREATE INDEX scan_hosts_of_user ON scan_hosts (user_id);

-- Search and statistics index: the open ports of a scan.
CREATE TABLE scan_open_ports (
    scan_id    INTEGER NOT NULL REFERENCES scans (id) ON DELETE CASCADE,
    user_id    INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    address    TEXT    NOT NULL,
    -- what identifies the device: its MAC when the host had one, else its address
    device_key TEXT    NOT NULL,
    port       INTEGER NOT NULL,
    protocol   TEXT    NOT NULL,
    -- service name, empty when not detected
    service    TEXT    NOT NULL
);

CREATE INDEX scan_open_ports_of_scan ON scan_open_ports (scan_id);
CREATE INDEX scan_open_ports_of_user ON scan_open_ports (user_id);

CREATE TABLE findings (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    scan_id      INTEGER NOT NULL REFERENCES scans (id) ON DELETE CASCADE,
    user_id      INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    severity     TEXT    NOT NULL,
    code         TEXT    NOT NULL,
    title        TEXT    NOT NULL,
    detail       TEXT    NOT NULL,
    host_address TEXT    NOT NULL,
    port         INTEGER,
    advice       TEXT    NOT NULL
);

CREATE INDEX findings_of_scan ON findings (scan_id);
CREATE INDEX findings_of_user ON findings (user_id);

CREATE TABLE devices (
    id         INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id    INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- last known address
    address    TEXT    NOT NULL,
    mac        TEXT,
    vendor     TEXT,
    hostname   TEXT,
    label      TEXT,
    notes      TEXT    NOT NULL DEFAULT '',
    os_family  TEXT,
    -- from the most recent sighting that scanned ports
    open_ports TEXT    NOT NULL DEFAULT '',
    first_seen INTEGER NOT NULL,
    last_seen  INTEGER NOT NULL,
    times_seen INTEGER NOT NULL,
    gateway    INTEGER NOT NULL DEFAULT 0,
    online     INTEGER NOT NULL DEFAULT 1,
    -- set by "Mark as known"
    known      INTEGER NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX devices_by_mac ON devices (user_id, mac) WHERE mac IS NOT NULL;
CREATE INDEX devices_by_address ON devices (user_id, address, last_seen DESC);
CREATE INDEX devices_latest_first ON devices (user_id, last_seen DESC);

CREATE TABLE device_sightings (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    device_id     INTEGER NOT NULL REFERENCES devices (id) ON DELETE CASCADE,
    user_id       INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- the scan job that saw the device; a job counts once per device
    job_id        TEXT    NOT NULL,
    -- empty when the scan is not kept in the history
    scan_id       INTEGER REFERENCES scans (id) ON DELETE SET NULL,
    seen_at       INTEGER NOT NULL,
    address       TEXT    NOT NULL,
    -- 0 when the scan did not look at ports: open_ports then says nothing
    ports_scanned INTEGER NOT NULL,
    open_ports    TEXT    NOT NULL,
    UNIQUE (device_id, job_id)
);

CREATE INDEX device_sightings_newest_first ON device_sightings (device_id, seen_at DESC);
CREATE INDEX device_sightings_of_scan ON device_sightings (scan_id);
CREATE INDEX device_sightings_of_user ON device_sightings (user_id);

CREATE TABLE captures (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id      INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    session_id   TEXT    NOT NULL,
    started_at   INTEGER NOT NULL,
    packets      INTEGER NOT NULL,
    bytes        INTEGER NOT NULL,
    -- where the user saved the packets; overrides what the summary says
    saved_file   TEXT,
    -- the complete CaptureSummary: counts and names, never packet contents
    summary_json TEXT    NOT NULL,
    UNIQUE (user_id, session_id)
);

CREATE INDEX captures_newest_first ON captures (user_id, started_at DESC, id DESC);

CREATE TABLE activity (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id      INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    at           INTEGER NOT NULL,
    kind         TEXT    NOT NULL,
    title        TEXT    NOT NULL,
    detail       TEXT    NOT NULL,
    -- id of the scan or capture the entry points to
    reference_id INTEGER
);

CREATE INDEX activity_newest_first ON activity (user_id, at DESC, id DESC);

CREATE TABLE view_usage (
    id        INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id   INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    view_id   TEXT    NOT NULL,
    shown_at  INTEGER NOT NULL,
    -- nanoseconds
    shown_for INTEGER NOT NULL
);

CREATE INDEX view_usage_by_time ON view_usage (user_id, shown_at);

CREATE TABLE terminal_sessions (
    id            INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id       INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    terminal_id   TEXT    NOT NULL,
    opened_at     INTEGER NOT NULL,
    closed_at     INTEGER,
    command_count INTEGER NOT NULL DEFAULT 0,
    UNIQUE (user_id, terminal_id)
);

CREATE INDEX terminal_sessions_by_time ON terminal_sessions (user_id, opened_at);

-- Only filled while the account has "record terminal commands" switched on.
CREATE TABLE terminal_commands (
    id           INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id      INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    terminal_id  TEXT    NOT NULL,
    at           INTEGER NOT NULL,
    command_line TEXT    NOT NULL
);

CREATE INDEX terminal_commands_by_time ON terminal_commands (user_id, at);
