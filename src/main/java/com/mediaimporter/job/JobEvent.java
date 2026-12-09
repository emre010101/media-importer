package com.mediaimporter.job;

import java.time.Instant;

public record JobEvent(
        long id,
        String jobId,
        JobStatus fromStatus,
        JobStatus toStatus,
        String reason,
        Instant createdAt
) {
}
