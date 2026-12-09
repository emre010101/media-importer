package com.mediaimporter.download;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.imports.VerificationService;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.JobUpdateConflictException;
import com.mediaimporter.source.SourceInfo;
import com.mediaimporter.source.SourceResolver;
import com.mediaimporter.source.SourceValidationException;
import com.mediaimporter.transmission.AddedTorrent;
import com.mediaimporter.transmission.TorrentAddResult;
import com.mediaimporter.transmission.TorrentFileMapper;
import com.mediaimporter.transmission.TorrentInfo;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.HashMap;
import java.util.List;
import java.util.Locale;
import java.util.Map;

@Component
public class DownloadCoordinator {

    private static final Logger log = LoggerFactory.getLogger(DownloadCoordinator.class);

    private final JobRepository jobs;
    private final JobFileRepository fileRepository;
    private final JobService jobService;
    private final SourceResolver sourceResolver;
    private final TransmissionClient transmission;
    private final VerificationService verification;
    private final AppProperties properties;
    private final Clock clock;

    public DownloadCoordinator(
            JobRepository jobs,
            JobFileRepository fileRepository,
            JobService jobService,
            SourceResolver sourceResolver,
            TransmissionClient transmission,
            VerificationService verification,
            AppProperties properties,
            Clock clock
    ) {
        this.jobs = jobs;
        this.fileRepository = fileRepository;
        this.jobService = jobService;
        this.sourceResolver = sourceResolver;
        this.transmission = transmission;
        this.verification = verification;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${app.download.poll-interval:15s}",
            initialDelayString = "${app.download.initial-delay:5s}")
    public void tick() {
        try {
            submitQueued();
        } catch (RuntimeException e) {
            log.error("Unexpected failure while submitting queued jobs", e);
        }
        try {
            pollActive();
        } catch (RuntimeException e) {
            log.error("Unexpected failure while polling downloads", e);
        }
    }

    private void submitQueued() {
        int active = jobs.findByStatuses(
                List.of(JobStatus.SUBMITTING, JobStatus.DOWNLOADING, JobStatus.VERIFYING), 1_000).size();
        int capacity = Math.max(0, properties.download().maxConcurrent() - active);
        if (capacity == 0) {
            return;
        }
        List<Job> due = jobs.findDue(JobStatus.QUEUED, clock.instant(), capacity);
        for (Job job : due) {
            Job submitting;
            try {
                submitting = jobService.transition(job, JobStatus.SUBMITTING, "submitting to Transmission");
            } catch (JobUpdateConflictException | com.mediaimporter.job.InvalidTransitionException e) {
                continue;
            }
            submit(submitting);
        }
    }

    private void submit(Job job) {
        String submittedHash = null;
        String submittedName = null;
        try {
            SourceInfo source = new SourceInfo(job.source(), job.sourceType(), job.sourceRedacted(),
                    job.torrentHash());
            TorrentAddResult result = transmission.add(
                    sourceResolver.resolve(source),
                    properties.media().completedDir().toString());
            AddedTorrent torrent = result.torrent();
            submittedHash = torrent.normalisedHash() != null
                    ? torrent.normalisedHash()
                    : job.torrentHash();
            submittedName = torrent.name();

            if (submittedHash != null) {
                var existing = jobs.findActiveByTorrentHash(submittedHash);
                if (existing.isPresent() && !existing.get().id().equals(job.id())) {
                    jobService.markNeedsReview(job,
                            "Torrent is already tracked by job " + existing.get().id());
                    return;
                }
            }

            Instant now = clock.instant();
            Job updated = jobService.save(job.withTorrent(
                    submittedHash, submittedName, properties.media().completedDir().toString(), now));
            updated = jobService.save(updated.withProgress(
                    0, 0, 0, 0, 0, now));
            jobService.transition(updated, JobStatus.DOWNLOADING,
                    result.isDuplicate() ? "torrent already existed in Transmission" : "torrent added");
        } catch (SourceValidationException e) {
            jobService.markFailed(job, "SOURCE_ERROR", e.getMessage());
        } catch (TransmissionException e) {
            handleSubmissionFailure(job, e);
        } catch (JobUpdateConflictException e) {
            reconcileSubmissionConflict(job, submittedHash, submittedName);
        } catch (RuntimeException e) {
            log.error("Unexpected submission failure for job {}", job.id(), e);
            safeFail(job, "SUBMISSION_ERROR", "Unexpected error while submitting the torrent");
        }
    }

    /**
     * A user can pause or cancel while {@code torrent_add} is in flight. In that
     * case the optimistic update loses, but Transmission already has the
     * torrent. Stop or remove it so the user's action is not silently undone.
     */
    private void reconcileSubmissionConflict(Job submitted, String hash, String name) {
        if (hash == null) {
            log.debug("Submission conflict for job {} before a torrent hash was known", submitted.id());
            return;
        }
        Job current = jobs.findById(submitted.id()).orElse(null);
        if (current == null) {
            log.warn("Submission conflict for job {} but the job no longer exists", submitted.id());
            return;
        }
        switch (current.status()) {
            case CANCELLED, FAILED -> {
                try {
                    transmission.remove(hash, false);
                } catch (TransmissionException e) {
                    log.warn("Could not remove torrent for {} job {}: {}",
                            current.status(), submitted.id(), e.getMessage());
                }
            }
            case PAUSED -> {
                try {
                    transmission.stop(hash);
                } catch (TransmissionException e) {
                    log.warn("Could not stop torrent for paused job {}: {}",
                            submitted.id(), e.getMessage());
                }
                if (current.torrentHash() == null) {
                    try {
                        jobService.save(current.withTorrent(hash, name,
                                properties.media().completedDir().toString(), clock.instant()));
                    } catch (RuntimeException e) {
                        log.debug("Could not attach torrent hash to paused job {}: {}",
                                submitted.id(), e.getMessage());
                    }
                }
            }
            default -> log.debug("Submission conflict for job {} in state {}",
                    submitted.id(), current.status());
        }
    }

    private void handleSubmissionFailure(Job job, TransmissionException exception) {
        String message = exception.getMessage();
        if (exception.kind() == TransmissionException.Kind.AUTHENTICATION) {
            jobService.markFailed(job, "TRANSMISSION_AUTH", message);
            return;
        }
        int retry = job.retryCount() + 1;
        if (retry > properties.imports().maxRetries()) {
            jobService.markFailed(job, "TRANSMISSION_UNAVAILABLE", message);
            return;
        }
        Instant now = clock.instant();
        Duration backoff = backoff(retry);
        Job queued = jobService.transition(
                job.withRetry(retry, now.plus(backoff), now),
                JobStatus.QUEUED,
                "submission failed; retrying in " + backoff.toSeconds() + "s");
        log.warn("Submission of job {} failed (attempt {}): {}", job.id(), retry, message);
        jobService.save(queued.withNextAttempt(now.plus(backoff), now));
    }

    private static Duration backoff(int retry) {
        long seconds = Math.min(300, 5L << Math.min(retry - 1, 6));
        return Duration.ofSeconds(seconds);
    }

    private void pollActive() {
        List<Job> active = jobs.findByStatuses(
                List.of(JobStatus.DOWNLOADING, JobStatus.VERIFYING), 500);
        List<String> hashes = active.stream()
                .map(Job::torrentHash)
                .filter(hash -> hash != null)
                .distinct()
                .toList();
        Map<String, TorrentInfo> torrents = new HashMap<>();
        if (!hashes.isEmpty()) {
            try {
                for (TorrentInfo torrent : transmission.getTorrents(hashes)) {
                    if (torrent.normalisedHash() != null) {
                        torrents.put(torrent.normalisedHash().toLowerCase(Locale.ROOT), torrent);
                    }
                }
            } catch (TransmissionException e) {
                log.warn("Could not poll Transmission: {}", e.getMessage());
                return;
            }
        }

        for (Job job : active) {
            try {
                pollJob(job, torrents);
            } catch (JobUpdateConflictException e) {
                log.debug("Skipped poll update conflict for job {}", job.id());
            } catch (RuntimeException e) {
                log.error("Unexpected failure while polling job {}", job.id(), e);
            }
        }
    }

    private void pollJob(Job job, Map<String, TorrentInfo> torrents) {
        if (job.torrentHash() == null) {
            jobService.markNeedsReview(job, "Job has no Transmission torrent hash");
            return;
        }
        TorrentInfo torrent = torrents.get(job.torrentHash().toLowerCase(Locale.ROOT));
        if (torrent == null) {
            jobService.markNeedsReview(job, "Torrent is no longer present in Transmission");
            return;
        }
        if (torrent.error() >= 2) {
            String detail = torrent.errorString() == null ? "unknown error" : torrent.errorString();
            jobService.markNeedsReview(job, "Transmission reported an error: " + detail);
            return;
        }
        if (torrent.status() == 0 && !torrent.complete()) {
            jobService.markNeedsReview(job, "Torrent was stopped outside the importer");
            return;
        }
        if (!torrent.files().isEmpty()) {
            fileRepository.replaceAll(job.id(), TorrentFileMapper.toJobFiles(job.id(), torrent));
        }

        Instant now = clock.instant();
        if (!torrent.metadataComplete()
                && metadataTimedOut(job, now, properties.download().metadataTimeout())) {
            jobService.markNeedsReview(job,
                    "Torrent metadata was not received within "
                            + properties.download().metadataTimeout().toSeconds() + "s");
            return;
        }

        long total = Math.max(0, torrent.totalSize());
        long downloaded = Math.max(0, total - Math.max(0, torrent.leftUntilDone()));
        long rate = Math.max(0, torrent.rateDownload());
        long eta = Math.max(0, torrent.eta());
        double progress = Math.max(0, Math.min(1, torrent.percentDone()));

        if (job.status() == JobStatus.VERIFYING) {
            verification.verify(job, torrent);
            return;
        }

        Job updated = jobService.save(job.withProgress(downloaded, total, progress, rate, eta, now));
        if (torrent.complete()) {
            Job verifying = jobService.transition(updated, JobStatus.VERIFYING, "download complete");
            verification.verify(verifying, torrent);
        }
    }

    /**
     * Magnets that never find metadata (no peers, dead swarm, invalid hash)
     * otherwise stay in {@code DOWNLOADING} indefinitely because Transmission
     * reports zero total bytes and zero progress.
     */
    static boolean metadataTimedOut(Job job, Instant now, Duration timeout) {
        if (job.createdAt() == null) {
            return false;
        }
        return Duration.between(job.createdAt(), now).compareTo(timeout) >= 0;
    }

    private void safeFail(Job job, String code, String message) {
        try {
            jobService.markFailed(job, code, message);
        } catch (RuntimeException e) {
            log.warn("Could not record failure for job {}: {}", job.id(), e.getMessage());
        }
    }
}
