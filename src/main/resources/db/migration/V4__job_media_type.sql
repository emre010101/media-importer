ALTER TABLE jobs ADD COLUMN media_type TEXT NOT NULL DEFAULT 'MOVIE'
    CHECK (media_type IN ('MOVIE', 'TV'));
