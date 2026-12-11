package com.mediaimporter.job;

import com.mediaimporter.media.MediaType;
import org.springframework.jdbc.core.RowMapper;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.springframework.stereotype.Repository;

import java.sql.ResultSet;
import java.sql.SQLException;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;

@Repository
public class JobRepository {

    private static final String COLUMNS = """
            id, source, source_type, source_redacted, media_type, title_hint, resolved_title, resolved_year,
            torrent_hash, torrent_name, status, progress, download_rate, eta_seconds, total_bytes,
            downloaded_bytes, download_dir, target_path, library_path, failure_code, failure_message,
            review_reason, selected_file_index, retry_count, next_attempt_at, created_at, updated_at,
            completed_at, movie_deleted_at, version
            """;

    private static final RowMapper<Job> MAPPER = JobRepository::map;

    private final JdbcClient jdbc;

    public JobRepository(JdbcClient jdbc) {
        this.jdbc = jdbc;
    }

    public List<Job> unlinkedCompletedAfter(String cursor, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM jobs WHERE id > :cursor AND status = 'COMPLETED' AND library_path IS NOT NULL
                 AND NOT EXISTS (SELECT 1 FROM catalog_jobs WHERE job_id = jobs.id)
                 ORDER BY id LIMIT :limit
                """).param("cursor", cursor).param("limit", limit).query(MAPPER).list();
    }

    public List<Job> catalogHistory(String catalogId) {
        return jdbc.sql("SELECT " + COLUMNS + """
                 FROM jobs WHERE id IN (SELECT job_id FROM catalog_jobs WHERE catalog_id = :id)
                 ORDER BY created_at DESC, id
                """).param("id", catalogId).query(MAPPER).list();
    }

    public boolean insert(Job job) {
        int rows = jdbc.sql("""
                        INSERT INTO jobs (id, source, source_type, source_redacted, media_type, title_hint,
                            resolved_title, resolved_year, torrent_hash, torrent_name, status, progress,
                            download_rate, eta_seconds, total_bytes, downloaded_bytes, download_dir,
                            target_path, library_path, failure_code, failure_message, review_reason,
                            selected_file_index, retry_count, next_attempt_at, created_at, updated_at,
                            completed_at, movie_deleted_at, version)
                        SELECT :id, :source, :sourceType, :sourceRedacted, :mediaType, :titleHint, :resolvedTitle,
                            :resolvedYear, :torrentHash, :torrentName, :status, :progress, :downloadRate,
                            :etaSeconds, :totalBytes, :downloadedBytes, :downloadDir, :targetPath,
                            :libraryPath, :failureCode, :failureMessage, :reviewReason, :selectedFileIndex,
                            :retryCount, :nextAttemptAt, :createdAt, :updatedAt, :completedAt, :movieDeletedAt, :version
                        WHERE :sourceType = 'MAGNET' OR NOT EXISTS (
                            SELECT 1 FROM jobs WHERE source_type = :sourceType AND source = :source
                              AND status NOT IN ('COMPLETED', 'CANCELLED')
                        )
                        """)
                .param("id", job.id())
                .param("source", job.source())
                .param("sourceType", job.sourceType().name())
                .param("sourceRedacted", job.sourceRedacted())
                .param("mediaType", job.mediaType().name())
                .param("titleHint", job.titleHint())
                .param("resolvedTitle", job.resolvedTitle())
                .param("resolvedYear", job.resolvedYear())
                .param("torrentHash", job.torrentHash())
                .param("torrentName", job.torrentName())
                .param("status", job.status().name())
                .param("progress", job.progress())
                .param("downloadRate", job.downloadRate())
                .param("etaSeconds", job.etaSeconds())
                .param("totalBytes", job.totalBytes())
                .param("downloadedBytes", job.downloadedBytes())
                .param("downloadDir", job.downloadDir())
                .param("targetPath", job.targetPath())
                .param("libraryPath", job.libraryPath())
                .param("failureCode", job.failureCode())
                .param("failureMessage", job.failureMessage())
                .param("reviewReason", job.reviewReason())
                .param("selectedFileIndex", job.selectedFileIndex())
                .param("retryCount", job.retryCount())
                .param("nextAttemptAt", job.nextAttemptAt() == null ? null : job.nextAttemptAt().toString())
                .param("createdAt", job.createdAt().toString())
                .param("updatedAt", job.updatedAt().toString())
                .param("completedAt", job.completedAt() == null ? null : job.completedAt().toString())
                .param("movieDeletedAt", job.movieDeletedAt() == null ? null : job.movieDeletedAt().toString())
                .param("version", job.version())
                .update();
        return rows == 1;
    }

    public boolean update(Job job, long expectedVersion) {
        int rows = jdbc.sql("""
                        UPDATE jobs SET
                            source = :source,
                            source_type = :sourceType,
                            source_redacted = :sourceRedacted,
                            title_hint = :titleHint,
                            resolved_title = :resolvedTitle,
                            resolved_year = :resolvedYear,
                            torrent_hash = :torrentHash,
                            torrent_name = :torrentName,
                            status = :status,
                            progress = :progress,
                            download_rate = :downloadRate,
                            eta_seconds = :etaSeconds,
                            total_bytes = :totalBytes,
                            downloaded_bytes = :downloadedBytes,
                            download_dir = :downloadDir,
                            target_path = :targetPath,
                            library_path = :libraryPath,
                            failure_code = :failureCode,
                            failure_message = :failureMessage,
                            review_reason = :reviewReason,
                            selected_file_index = :selectedFileIndex,
                            retry_count = :retryCount,
                            next_attempt_at = :nextAttemptAt,
                            updated_at = :updatedAt,
                            completed_at = :completedAt,
                            movie_deleted_at = :movieDeletedAt,
                            version = :version
                        WHERE id = :id AND version = :expectedVersion
                        """)
                .param("source", job.source())
                .param("sourceType", job.sourceType().name())
                .param("sourceRedacted", job.sourceRedacted())
                .param("titleHint", job.titleHint())
                .param("resolvedTitle", job.resolvedTitle())
                .param("resolvedYear", job.resolvedYear())
                .param("torrentHash", job.torrentHash())
                .param("torrentName", job.torrentName())
                .param("status", job.status().name())
                .param("progress", job.progress())
                .param("downloadRate", job.downloadRate())
                .param("etaSeconds", job.etaSeconds())
                .param("totalBytes", job.totalBytes())
                .param("downloadedBytes", job.downloadedBytes())
                .param("downloadDir", job.downloadDir())
                .param("targetPath", job.targetPath())
                .param("libraryPath", job.libraryPath())
                .param("failureCode", job.failureCode())
                .param("failureMessage", job.failureMessage())
                .param("reviewReason", job.reviewReason())
                .param("selectedFileIndex", job.selectedFileIndex())
                .param("retryCount", job.retryCount())
                .param("nextAttemptAt", job.nextAttemptAt() == null ? null : job.nextAttemptAt().toString())
                .param("updatedAt", job.updatedAt().toString())
                .param("completedAt", job.completedAt() == null ? null : job.completedAt().toString())
                .param("movieDeletedAt", job.movieDeletedAt() == null ? null : job.movieDeletedAt().toString())
                .param("version", job.version())
                .param("id", job.id())
                .param("expectedVersion", expectedVersion)
                .update();
        return rows == 1;
    }

    public Optional<Job> findById(String id) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE id = :id")
                .param("id", id)
                .query(MAPPER)
                .optional();
    }

    public Optional<Job> findByTorrentHash(String hash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE torrent_hash = :hash"
                        + " ORDER BY created_at DESC LIMIT 1")
                .param("hash", hash)
                .query(MAPPER)
                .optional();
    }

    /**
     * Only non-terminal jobs reserve a torrent hash. A completed or cancelled
     * job must not stop the user from adding the same torrent again.
     */
    public Optional<Job> findActiveByTorrentHash(String hash) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE torrent_hash = :hash"
                        + " AND status NOT IN (:completed, :cancelled)"
                        + " ORDER BY created_at DESC LIMIT 1")
                .param("hash", hash)
                .param("completed", JobStatus.COMPLETED.name())
                .param("cancelled", JobStatus.CANCELLED.name())
                .query(MAPPER)
                .optional();
    }

    public List<Job> findByStatuses(List<JobStatus> statuses, int limit) {
        if (statuses.isEmpty()) {
            return List.of();
        }
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        List<String> placeholders = new ArrayList<>();
        for (int i = 0; i < statuses.size(); i++) {
            String name = "status" + i;
            placeholders.add(":" + name);
            params.put(name, statuses.get(i).name());
        }
        params.put("limit", limit);
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE status IN ("
                        + String.join(",", placeholders) + ") ORDER BY created_at LIMIT :limit")
                .params(params)
                .query(MAPPER)
                .list();
    }

    public List<Job> findDue(JobStatus status, Instant now, int limit) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE status = :status"
                        + " AND (next_attempt_at IS NULL OR next_attempt_at <= :now)"
                        + " ORDER BY created_at LIMIT :limit")
                .param("status", status.name())
                .param("now", now.toString())
                .param("limit", limit)
                .query(MAPPER)
                .list();
    }

    public List<Job> findPage(List<JobStatus> statuses, String query, Boolean movieDeleted, MediaType mediaType,
                              int limit, long offset) {
        QueryParts parts = queryParts(statuses, query, movieDeleted, mediaType);
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs" + parts.where()
                        + " ORDER BY created_at DESC, id LIMIT :limit OFFSET :offset")
                .params(parts.params())
                .param("limit", limit)
                .param("offset", offset)
                .query(MAPPER)
                .list();
    }

    public long count(List<JobStatus> statuses, String query, Boolean movieDeleted, MediaType mediaType) {
        QueryParts parts = queryParts(statuses, query, movieDeleted, mediaType);
        Long count = jdbc.sql("SELECT COUNT(*) FROM jobs" + parts.where())
                .params(parts.params())
                .query(Long.class)
                .single();
        return count == null ? 0 : count;
    }

    public boolean existsByTorrentHash(String hash) {
        return findByTorrentHash(hash).isPresent();
    }

    public List<Job> findImportedMoviesAt(String libraryPath) {
        return jdbc.sql("SELECT " + COLUMNS + " FROM jobs WHERE library_path = :path"
                        + " AND status = 'COMPLETED' AND media_type = 'MOVIE' AND movie_deleted_at IS NULL"
                        + " ORDER BY completed_at DESC, id")
                .param("path", libraryPath)
                .query(MAPPER)
                .list();
    }

    public int countByStatus(JobStatus status) {
        Long count = jdbc.sql("SELECT COUNT(*) FROM jobs WHERE status = :status")
                .param("status", status.name())
                .query(Long.class)
                .single();
        return count == null ? 0 : count.intValue();
    }

    public int countAll() {
        Long count = jdbc.sql("SELECT COUNT(*) FROM jobs").query(Long.class).single();
        return count == null ? 0 : count.intValue();
    }

    private QueryParts queryParts(List<JobStatus> statuses, String query, Boolean movieDeleted, MediaType mediaType) {
        List<String> clauses = new ArrayList<>();
        java.util.Map<String, Object> params = new java.util.LinkedHashMap<>();
        if (!statuses.isEmpty()) {
            clauses.add("status IN (:statuses)");
            params.put("statuses", statuses.stream().map(JobStatus::name).toList());
        }
        if (movieDeleted != null) {
            clauses.add("status = 'COMPLETED' AND media_type = 'MOVIE' AND library_path IS NOT NULL");
            clauses.add(movieDeleted ? "movie_deleted_at IS NOT NULL" : "movie_deleted_at IS NULL");
        }
        if (mediaType != null) {
            clauses.add("media_type = :mediaType");
            params.put("mediaType", mediaType.name());
        }
        if (query != null && !query.isBlank()) {
            clauses.add("(LOWER(source_redacted) LIKE :query OR LOWER(COALESCE(torrent_name, '')) LIKE :query"
                    + " OR LOWER(COALESCE(title_hint, '')) LIKE :query"
                    + " OR LOWER(COALESCE(resolved_title, '')) LIKE :query)");
            params.put("query", "%" + query.toLowerCase(java.util.Locale.ROOT) + "%");
        }
        String where = clauses.isEmpty() ? "" : " WHERE " + String.join(" AND ", clauses);
        return new QueryParts(where, params);
    }

    private record QueryParts(String where, java.util.Map<String, Object> params) {
    }

    private static Job map(ResultSet rs, int rowNum) throws SQLException {
        return new Job(
                rs.getString("id"),
                rs.getString("source"),
                SourceType.valueOf(rs.getString("source_type")),
                rs.getString("source_redacted"),
                MediaType.valueOf(rs.getString("media_type")),
                rs.getString("title_hint"),
                rs.getString("resolved_title"),
                nullableInt(rs, "resolved_year"),
                rs.getString("torrent_hash"),
                rs.getString("torrent_name"),
                JobStatus.valueOf(rs.getString("status")),
                rs.getDouble("progress"),
                rs.getLong("download_rate"),
                rs.getLong("eta_seconds"),
                rs.getLong("total_bytes"),
                rs.getLong("downloaded_bytes"),
                rs.getString("download_dir"),
                rs.getString("target_path"),
                rs.getString("library_path"),
                rs.getString("failure_code"),
                rs.getString("failure_message"),
                rs.getString("review_reason"),
                nullableInt(rs, "selected_file_index"),
                rs.getInt("retry_count"),
                instant(rs, "next_attempt_at"),
                Instant.parse(rs.getString("created_at")),
                Instant.parse(rs.getString("updated_at")),
                instant(rs, "completed_at"),
                instant(rs, "movie_deleted_at"),
                rs.getLong("version"));
    }

    private static Integer nullableInt(ResultSet rs, String column) throws SQLException {
        int value = rs.getInt(column);
        return rs.wasNull() ? null : value;
    }

    private static Instant instant(ResultSet rs, String column) throws SQLException {
        String value = rs.getString(column);
        return value == null ? null : Instant.parse(value);
    }
}
