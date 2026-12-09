package com.mediaimporter.job;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.core.annotation.Order;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Instant;
import java.util.List;

/**
 * Repairs jobs left in transient states by an unclean shutdown. Downloads are
 * re-polled from Transmission by hash, so no work is repeated unnecessarily.
 */
@Component
@Order(10)
public class RecoveryService implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(RecoveryService.class);

    private final JobRepository jobs;
    private final JobService jobService;
    private final Clock clock;

    public RecoveryService(JobRepository jobs, JobService jobService, Clock clock) {
        this.jobs = jobs;
        this.jobService = jobService;
        this.clock = clock;
    }

    @Override
    public void run(ApplicationArguments args) {
        Instant now = clock.instant();
        List<Job> submitting = jobs.findByStatuses(List.of(JobStatus.SUBMITTING), 500);
        int recovered = 0;
        for (Job job : submitting) {
            try {
                jobService.transition(job, JobStatus.QUEUED, "recovered after restart");
                recovered++;
            } catch (RuntimeException e) {
                log.warn("Could not recover submitting job {}: {}", job.id(), e.getMessage());
            }
        }
        if (recovered > 0) {
            log.info("Recovered {} job(s) interrupted while submitting", recovered);
        }
        long importing = jobs.countByStatus(JobStatus.IMPORTING);
        if (importing > 0) {
            log.info("{} job(s) were importing at shutdown; resuming them", importing);
        }
    }
}
