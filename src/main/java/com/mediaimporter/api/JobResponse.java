package com.mediaimporter.api;

import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobStateMachine;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.media.MediaType;

import java.time.Instant;
import java.util.List;

public record JobResponse(
        String id,
        JobStatus status,
        MediaType mediaType,
        String sourceType,
        String source,
        String title,
        Integer year,
        String torrentHash,
        String torrentName,
        double progress,
        long downloadedBytes,
        long totalBytes,
        long downloadRate,
        long etaSeconds,
        String failureCode,
        String failureMessage,
        String reviewReason,
        Integer selectedFileIndex,
        String libraryPath,
        int retryCount,
        Instant createdAt,
        Instant updatedAt,
        Instant completedAt,
        Instant movieDeletedAt,
        Instant nextAttemptAt,
        List<JobStatus> allowedTransitions
) {

    public static JobResponse from(Job job) {
        String title = job.resolvedTitle() != null ? job.resolvedTitle() : job.titleHint();
        return new JobResponse(
                job.id(),
                job.status(),
                job.mediaType(),
                job.sourceType().name(),
                job.sourceRedacted(),
                title,
                job.resolvedYear(),
                job.torrentHash(),
                job.torrentName(),
                job.progress(),
                job.downloadedBytes(),
                job.totalBytes(),
                job.downloadRate(),
                job.etaSeconds(),
                job.failureCode(),
                job.failureMessage(),
                job.reviewReason(),
                job.selectedFileIndex(),
                job.libraryPath(),
                job.retryCount(),
                job.createdAt(),
                job.updatedAt(),
                job.completedAt(),
                job.movieDeletedAt(),
                job.nextAttemptAt(),
                JobStateMachine.allowedTargets(job.status()).stream()
                        .sorted()
                        .toList());
    }
}
