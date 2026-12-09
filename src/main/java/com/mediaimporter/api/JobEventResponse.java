package com.mediaimporter.api;

import com.mediaimporter.job.JobEvent;

import java.time.Instant;

public record JobEventResponse(
        long id,
        String jobId,
        String fromStatus,
        String toStatus,
        String reason,
        Instant createdAt
) {
    public static JobEventResponse from(JobEvent event) {
        return new JobEventResponse(
                event.id(),
                event.jobId(),
                event.fromStatus() == null ? null : event.fromStatus().name(),
                event.toStatus().name(),
                event.reason(),
                event.createdAt());
    }
}
