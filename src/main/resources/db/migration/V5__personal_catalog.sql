CREATE TABLE catalog_items (
    id              TEXT PRIMARY KEY NOT NULL,
    media_type      TEXT NOT NULL CHECK (media_type IN ('MOVIE', 'TV')),
    title           TEXT NOT NULL,
    title_key       TEXT NOT NULL,
    release_year    INTEGER,
    tmdb_id         INTEGER,
    imdb_id         TEXT,
    metadata        TEXT,
    watched         INTEGER NOT NULL DEFAULT 0,
    favourite       INTEGER NOT NULL DEFAULT 0,
    watchlist       INTEGER NOT NULL DEFAULT 0,
    personal_rating REAL CHECK (personal_rating BETWEEN 0 AND 10),
    notes           TEXT,
    created_at      TEXT NOT NULL,
    UNIQUE (media_type, tmdb_id),
    UNIQUE (media_type, imdb_id)
);

CREATE INDEX catalog_title_lookup ON catalog_items (media_type, title_key, release_year);

CREATE TABLE catalog_viewings (
    id           TEXT PRIMARY KEY NOT NULL,
    catalog_id   TEXT NOT NULL REFERENCES catalog_items(id),
    viewed_on    TEXT,
    platform     TEXT,
    recorded_at  TEXT NOT NULL
);

CREATE INDEX catalog_viewings_by_item ON catalog_viewings (catalog_id, recorded_at);

CREATE TABLE catalog_locations (
    media_type   TEXT NOT NULL,
    library_key  TEXT NOT NULL,
    catalog_id   TEXT NOT NULL REFERENCES catalog_items(id),
    PRIMARY KEY (media_type, library_key)
);

CREATE TABLE catalog_jobs (
    job_id     TEXT PRIMARY KEY NOT NULL REFERENCES jobs(id),
    catalog_id TEXT NOT NULL REFERENCES catalog_items(id)
);

CREATE INDEX catalog_jobs_by_item ON catalog_jobs (catalog_id);
