-- Nearby Wi-Fi networks from passive surveys, and the switch that allows recording them.
-- Instants are nanoseconds since the epoch. Booleans are 0 or 1.

ALTER TABLE settings ADD COLUMN record_wifi INTEGER NOT NULL DEFAULT 1;

CREATE TABLE wifi_surveys (
    id       INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id  INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    taken_at INTEGER NOT NULL,
    -- the adapter that listened, e.g. "Wi-Fi"
    adapter  TEXT    NOT NULL,
    networks INTEGER NOT NULL
);

CREATE INDEX wifi_surveys_newest_first ON wifi_surveys (user_id, taken_at DESC, id DESC);

-- One row per radio heard: name, radio address, signal, channel and protection. Nothing more.
CREATE TABLE wifi_sightings (
    survey_id  INTEGER NOT NULL REFERENCES wifi_surveys (id) ON DELETE CASCADE,
    user_id    INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    -- empty for a hidden network
    ssid       TEXT    NOT NULL,
    bssid      TEXT    NOT NULL,
    signal_dbm INTEGER NOT NULL,
    -- "2.4 GHz", "5 GHz" or "6 GHz"
    band       TEXT    NOT NULL,
    channel    INTEGER NOT NULL,
    -- WifiSecurity name, e.g. WPA2
    security   TEXT    NOT NULL
);

CREATE INDEX wifi_sightings_of_survey ON wifi_sightings (survey_id);
CREATE INDEX wifi_sightings_of_user ON wifi_sightings (user_id);
