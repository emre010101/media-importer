-- Terminal jobs (COMPLETED, CANCELLED) no longer reserve their torrent hash,
-- so a user can re-add a torrent that was already imported or later cancelled.
-- Active jobs are still unique per hash.
DROP INDEX IF EXISTS idx_jobs_torrent_hash;

CREATE UNIQUE INDEX idx_jobs_torrent_hash_active
    ON jobs(torrent_hash)
    WHERE torrent_hash IS NOT NULL
      AND status NOT IN ('COMPLETED', 'CANCELLED');
