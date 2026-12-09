package com.mediaimporter.job;

import java.util.EnumMap;
import java.util.EnumSet;
import java.util.Map;
import java.util.Set;

import static com.mediaimporter.job.JobStatus.CANCELLED;
import static com.mediaimporter.job.JobStatus.COMPLETED;
import static com.mediaimporter.job.JobStatus.DOWNLOADING;
import static com.mediaimporter.job.JobStatus.FAILED;
import static com.mediaimporter.job.JobStatus.IMPORTING;
import static com.mediaimporter.job.JobStatus.NEEDS_REVIEW;
import static com.mediaimporter.job.JobStatus.PAUSED;
import static com.mediaimporter.job.JobStatus.QUEUED;
import static com.mediaimporter.job.JobStatus.READY_TO_IMPORT;
import static com.mediaimporter.job.JobStatus.SUBMITTING;
import static com.mediaimporter.job.JobStatus.VERIFYING;

/**
 * Explicit state machine. Every persisted status change must pass through here.
 */
public final class JobStateMachine {

    private static final Map<JobStatus, Set<JobStatus>> ALLOWED = new EnumMap<>(JobStatus.class);

    static {
        ALLOWED.put(QUEUED, EnumSet.of(SUBMITTING, PAUSED, CANCELLED, FAILED));
        ALLOWED.put(SUBMITTING, EnumSet.of(DOWNLOADING, QUEUED, PAUSED, NEEDS_REVIEW, FAILED, CANCELLED));
        ALLOWED.put(DOWNLOADING, EnumSet.of(VERIFYING, PAUSED, NEEDS_REVIEW, FAILED, CANCELLED));
        ALLOWED.put(VERIFYING, EnumSet.of(READY_TO_IMPORT, DOWNLOADING, PAUSED, NEEDS_REVIEW, FAILED, CANCELLED));
        ALLOWED.put(READY_TO_IMPORT, EnumSet.of(IMPORTING, NEEDS_REVIEW, FAILED, CANCELLED));
        ALLOWED.put(IMPORTING, EnumSet.of(COMPLETED, NEEDS_REVIEW, FAILED, CANCELLED));
        ALLOWED.put(PAUSED, EnumSet.of(QUEUED, DOWNLOADING, CANCELLED, FAILED));
        ALLOWED.put(NEEDS_REVIEW, EnumSet.of(QUEUED, READY_TO_IMPORT, CANCELLED, FAILED));
        ALLOWED.put(FAILED, EnumSet.of(QUEUED, CANCELLED));
        ALLOWED.put(COMPLETED, EnumSet.noneOf(JobStatus.class));
        ALLOWED.put(CANCELLED, EnumSet.noneOf(JobStatus.class));
    }

    private JobStateMachine() {
    }

    public static boolean canTransition(JobStatus from, JobStatus to) {
        return ALLOWED.getOrDefault(from, Set.of()).contains(to);
    }

    public static void requireTransition(JobStatus from, JobStatus to) {
        if (!canTransition(from, to)) {
            throw new InvalidTransitionException(from, to);
        }
    }

    public static Set<JobStatus> allowedTargets(JobStatus from) {
        return Set.copyOf(ALLOWED.getOrDefault(from, Set.of()));
    }
}
