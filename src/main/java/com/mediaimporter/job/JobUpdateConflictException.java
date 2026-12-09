package com.mediaimporter.job;

public class JobUpdateConflictException extends RuntimeException {

    public JobUpdateConflictException(String jobId) {
        super("Job " + jobId + " was modified by another operation");
    }
}
