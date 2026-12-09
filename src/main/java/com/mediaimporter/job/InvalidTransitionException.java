package com.mediaimporter.job;

import com.mediaimporter.common.ApiException;
import org.springframework.http.HttpStatus;

public class InvalidTransitionException extends ApiException {

    private final JobStatus from;
    private final JobStatus to;

    public InvalidTransitionException(JobStatus from, JobStatus to) {
        super(HttpStatus.CONFLICT, "INVALID_TRANSITION",
                "Cannot move job from " + from + " to " + to);
        this.from = from;
        this.to = to;
    }

    public JobStatus from() {
        return from;
    }

    public JobStatus to() {
        return to;
    }
}
