CREATE TABLE jobs (
    id                  TEXT PRIMARY KEY,
    source              TEXT NOT NULL,
    source_type         TEXT NOT NULL,
    source_redacted     TEXT NOT NULL,
    title_hint          TEXT,
    resolved_title      TEXT,
    resolved_year       INTEGER,
    torrent_hash        TEXT,
    torrent_name        TEXT,
    status              TEXT NOT NULL,
    progress            REAL NOT NULL DEFAULT 0,
    download_rate       INTEGER NOT NULL DEFAULT 0,
    eta_seconds         INTEGER NOT NULL DEFAULT 0,
    total_bytes         INTEGER NOT NULL DEFAULT 0,
    downloaded_bytes    INTEGER NOT NULL DEFAULT 0,
    download_dir        TEXT,
    target_path         TEXT,
    library_path        TEXT,
    failure_code        TEXT,
    failure_message     TEXT,
    review_reason       TEXT,
    selected_file_index INTEGER,
    retry_count         INTEGER NOT NULL DEFAULT 0,
    next_attempt_at     TEXT,
    created_at          TEXT NOT NULL,
    updated_at          TEXT NOT NULL,
    completed_at        TEXT,
    version             INTEGER NOT NULL DEFAULT 0
);

CREATE UNIQUE INDEX idx_jobs_torrent_hash ON jobs(torrent_hash) WHERE torrent_hash IS NOT NULL;
CREATE INDEX idx_jobs_status ON jobs(status);
CREATE INDEX idx_jobs_created_at ON jobs(created_at);

CREATE TABLE job_events (
    id          INTEGER PRIMARY KEY AUTOINCREMENT,
    job_id      TEXT NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    from_status TEXT,
    to_status   TEXT NOT NULL,
    reason      TEXT,
    created_at  TEXT NOT NULL
);

CREATE INDEX idx_job_events_job ON job_events(job_id, id);

CREATE TABLE job_files (
    job_id          TEXT NOT NULL REFERENCES jobs(id) ON DELETE CASCADE,
    file_index      INTEGER NOT NULL,
    path            TEXT NOT NULL,
    size            INTEGER NOT NULL,
    bytes_completed INTEGER NOT NULL DEFAULT 0,
    wanted          INTEGER NOT NULL DEFAULT 1,
    video           INTEGER NOT NULL DEFAULT 0,
    PRIMARY KEY (job_id, file_index)
);
