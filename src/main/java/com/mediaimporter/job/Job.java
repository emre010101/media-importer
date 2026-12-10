package com.mediaimporter.job;

import com.mediaimporter.media.MediaType;
import java.time.Instant;

/**
 * Immutable view of a persisted job. Updates are explicit copies so that every
 * state change can be written with an optimistic version check.
 */
public record Job(
        String id,
        String source,
        SourceType sourceType,
        String sourceRedacted,
        MediaType mediaType,
        String titleHint,
        String resolvedTitle,
        Integer resolvedYear,
        String torrentHash,
        String torrentName,
        JobStatus status,
        double progress,
        long downloadRate,
        long etaSeconds,
        long totalBytes,
        long downloadedBytes,
        String downloadDir,
        String targetPath,
        String libraryPath,
        String failureCode,
        String failureMessage,
        String reviewReason,
        Integer selectedFileIndex,
        int retryCount,
        Instant nextAttemptAt,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant movieDeletedAt,
        long version
) {

    public Job withStatus(JobStatus newStatus, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, newStatus, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, failureCode, failureMessage,
                reviewReason, selectedFileIndex, retryCount, nextAttemptAt, createdAt, now,
                completedAt, movieDeletedAt, version);
    }

    public Job withTorrent(String hash, String name, String directory, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                hash, name, status, progress, downloadRate, etaSeconds, totalBytes, downloadedBytes,
                directory, targetPath, libraryPath, failureCode, failureMessage, reviewReason,
                selectedFileIndex, retryCount, nextAttemptAt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withProgress(long downloaded, long total, double percentage, long rate, long eta, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, percentage, rate, eta, total, downloaded,
                downloadDir, targetPath, libraryPath, failureCode, failureMessage, reviewReason,
                selectedFileIndex, retryCount, nextAttemptAt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withFailure(String code, String message, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, code, message, null,
                selectedFileIndex, retryCount, nextAttemptAt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withReview(String reason, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, null, null,
                reason, selectedFileIndex, retryCount, nextAttemptAt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withRetry(int attempts, Instant nextAttempt, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, failureCode, failureMessage,
                reviewReason, selectedFileIndex, attempts, nextAttempt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withSelection(String title, Integer year, Integer fileIndex, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, title, year, torrentHash,
                torrentName, status, progress, downloadRate, etaSeconds, totalBytes, downloadedBytes,
                downloadDir, targetPath, libraryPath, failureCode, failureMessage, reviewReason,
                fileIndex, retryCount, nextAttemptAt, createdAt, now, completedAt, movieDeletedAt, version);
    }

    public Job withPaths(String target, String library, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, target, library, failureCode, failureMessage,
                reviewReason, selectedFileIndex, retryCount, nextAttemptAt, createdAt, now,
                completedAt, movieDeletedAt, version);
    }

    public Job withCompleted(String libraryPath, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, JobStatus.COMPLETED, progress, downloadRate, etaSeconds,
                totalBytes, downloadedBytes, downloadDir, targetPath, libraryPath, null, null, null,
                selectedFileIndex, retryCount, null, createdAt, now, now, null, version);
    }

    public Job withMovieDeleted(Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, failureCode, failureMessage,
                reviewReason, selectedFileIndex, retryCount, nextAttemptAt, createdAt, now,
                completedAt, now, version);
    }

    public Job withVersion(long newVersion) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, failureCode, failureMessage,
                reviewReason, selectedFileIndex, retryCount, nextAttemptAt, createdAt, updatedAt,
                completedAt, movieDeletedAt, newVersion);
    }

    public Job withNextAttempt(Instant nextAttempt, Instant now) {
        return new Job(id, source, sourceType, sourceRedacted, mediaType, titleHint, resolvedTitle, resolvedYear,
                torrentHash, torrentName, status, progress, downloadRate, etaSeconds, totalBytes,
                downloadedBytes, downloadDir, targetPath, libraryPath, failureCode, failureMessage,
                reviewReason, selectedFileIndex, retryCount, nextAttempt, createdAt, now, completedAt, movieDeletedAt, version);
    }
}
