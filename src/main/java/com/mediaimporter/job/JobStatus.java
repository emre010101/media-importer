package com.mediaimporter.job;

import java.util.EnumSet;
import java.util.Set;

/**
 * Lifecycle of an import job. Persisted by name, so names must remain stable.
 */
public enum JobStatus {
    QUEUED,
    SUBMITTING,
    DOWNLOADING,
    VERIFYING,
    READY_TO_IMPORT,
    IMPORTING,
    NEEDS_REVIEW,
    COMPLETED,
    PAUSED,
    FAILED,
    CANCELLED;

    public boolean terminal() {
        return this == COMPLETED || this == CANCELLED;
    }

    public boolean activeDownload() {
        return this == SUBMITTING || this == DOWNLOADING || this == VERIFYING;
    }

    public boolean inLibraryPipeline() {
        return this == READY_TO_IMPORT || this == IMPORTING;
    }

    static Set<JobStatus> initial() {
        return EnumSet.of(QUEUED);
    }
}
