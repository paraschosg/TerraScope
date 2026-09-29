-- Accounts and their settings.
-- Instants are nanoseconds since the epoch. Booleans are 0 or 1.

CREATE TABLE users (
    id                          INTEGER PRIMARY KEY AUTOINCREMENT,
    username                    TEXT    NOT NULL,
    -- the user name in lower case: what makes user names unique ignoring case
    username_key                TEXT    NOT NULL UNIQUE,
    display_name                TEXT    NOT NULL,
    -- Argon2id in PHC form: parameters, salt and hash in one string
    password_hash               TEXT    NOT NULL,
    created_at                  INTEGER NOT NULL,
    last_sign_in_at             INTEGER,
    authorized_use_acknowledged INTEGER NOT NULL DEFAULT 0,
    -- wrong passwords since the last success or lock-out
    failed_attempts             INTEGER NOT NULL DEFAULT 0,
    -- lock-outs since the last success; decides how long the next one lasts
    lockouts                    INTEGER NOT NULL DEFAULT 0,
    locked_until                INTEGER
);

CREATE TABLE settings (
    user_id                  INTEGER PRIMARY KEY REFERENCES users (id) ON DELETE CASCADE,
    record_scans             INTEGER NOT NULL,
    record_devices           INTEGER NOT NULL,
    record_capture_summaries INTEGER NOT NULL,
    record_usage             INTEGER NOT NULL,
    record_terminal_commands INTEGER NOT NULL,
    reduced_motion           INTEGER NOT NULL,
    nmap_path                TEXT    NOT NULL,
    default_timing           TEXT    NOT NULL,
    max_packets_per_capture  INTEGER NOT NULL,
    terminal_shell           TEXT    NOT NULL,
    terminal_font_size       INTEGER NOT NULL
);
