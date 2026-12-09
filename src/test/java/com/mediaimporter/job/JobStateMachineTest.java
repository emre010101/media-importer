package com.mediaimporter.job;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobStateMachineTest {

    @Test
    void allowsTheHappyPath() {
        assertTrue(JobStateMachine.canTransition(JobStatus.QUEUED, JobStatus.SUBMITTING));
        assertTrue(JobStateMachine.canTransition(JobStatus.SUBMITTING, JobStatus.DOWNLOADING));
        assertTrue(JobStateMachine.canTransition(JobStatus.DOWNLOADING, JobStatus.VERIFYING));
        assertTrue(JobStateMachine.canTransition(JobStatus.VERIFYING, JobStatus.READY_TO_IMPORT));
        assertTrue(JobStateMachine.canTransition(JobStatus.READY_TO_IMPORT, JobStatus.IMPORTING));
        assertTrue(JobStateMachine.canTransition(JobStatus.IMPORTING, JobStatus.COMPLETED));
    }

    @Test
    void allowsPauseResumeAndReviewPaths() {
        assertTrue(JobStateMachine.canTransition(JobStatus.QUEUED, JobStatus.PAUSED));
        assertTrue(JobStateMachine.canTransition(JobStatus.DOWNLOADING, JobStatus.PAUSED));
        assertTrue(JobStateMachine.canTransition(JobStatus.PAUSED, JobStatus.DOWNLOADING));
        assertTrue(JobStateMachine.canTransition(JobStatus.PAUSED, JobStatus.QUEUED));
        assertTrue(JobStateMachine.canTransition(JobStatus.VERIFYING, JobStatus.NEEDS_REVIEW));
        assertTrue(JobStateMachine.canTransition(JobStatus.NEEDS_REVIEW, JobStatus.READY_TO_IMPORT));
        assertTrue(JobStateMachine.canTransition(JobStatus.NEEDS_REVIEW, JobStatus.QUEUED));
        assertTrue(JobStateMachine.canTransition(JobStatus.FAILED, JobStatus.QUEUED));
        assertFalse(JobStateMachine.canTransition(JobStatus.READY_TO_IMPORT, JobStatus.PAUSED));
    }

    @Test
    void rejectsSkippedAndTerminalTransitions() {
        assertFalse(JobStateMachine.canTransition(JobStatus.QUEUED, JobStatus.COMPLETED));
        assertFalse(JobStateMachine.canTransition(JobStatus.DOWNLOADING, JobStatus.IMPORTING));
        assertFalse(JobStateMachine.canTransition(JobStatus.COMPLETED, JobStatus.QUEUED));
        assertFalse(JobStateMachine.canTransition(JobStatus.CANCELLED, JobStatus.QUEUED));
        assertThrows(InvalidTransitionException.class,
                () -> JobStateMachine.requireTransition(JobStatus.QUEUED, JobStatus.IMPORTING));
    }

    @Test
    void exposesAllowedTargets() {
        assertTrue(JobStateMachine.allowedTargets(JobStatus.READY_TO_IMPORT)
                .contains(JobStatus.IMPORTING));
        assertTrue(JobStateMachine.allowedTargets(JobStatus.COMPLETED).isEmpty());
    }
}
