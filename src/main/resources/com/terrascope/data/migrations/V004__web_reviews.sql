-- Passive web reviews: the targets reviewed, the findings and redacted evidence, and the switch
-- that allows recording them. Instants are nanoseconds since the epoch. Booleans are 0 or 1.
-- Nothing here holds credentials: evidence is redacted before it is stored.

ALTER TABLE settings ADD COLUMN record_web_scans INTEGER NOT NULL DEFAULT 1;

CREATE TABLE web_reviews (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    user_id     INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    job_id      TEXT    NOT NULL,
    started_at  INTEGER NOT NULL,
    finished_at INTEGER NOT NULL,
    -- the in-scope origins reviewed, separated by spaces
    origins     TEXT    NOT NULL,
    -- 1 for a spider run, 0 for a proxy session
    spider      INTEGER NOT NULL,
    exchanges   INTEGER NOT NULL,
    findings    INTEGER NOT NULL,
    UNIQUE (user_id, job_id)
);

CREATE INDEX web_reviews_newest_first ON web_reviews (user_id, started_at DESC, id DESC);

-- One row per finding: the risk, what was found and a redacted excerpt. Never a credential.
CREATE TABLE web_findings (
    review_id  INTEGER NOT NULL REFERENCES web_reviews (id) ON DELETE CASCADE,
    user_id    INTEGER NOT NULL REFERENCES users (id) ON DELETE CASCADE,
    severity   TEXT    NOT NULL,
    confidence TEXT    NOT NULL,
    code       TEXT    NOT NULL,
    name       TEXT    NOT NULL,
    cwe_id     INTEGER NOT NULL,
    url        TEXT    NOT NULL,
    -- already redacted when stored
    evidence   TEXT    NOT NULL
);

CREATE INDEX web_findings_of_review ON web_findings (review_id);
CREATE INDEX web_findings_of_user ON web_findings (user_id);
