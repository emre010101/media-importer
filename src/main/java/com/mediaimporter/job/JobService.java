package com.mediaimporter.job;

import com.mediaimporter.common.ApiException;
import com.mediaimporter.common.PageResponse;
import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.imports.DownloadedFileCleaner;
import com.mediaimporter.source.SourceInfo;
import com.mediaimporter.source.SourceValidator;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.dao.DataAccessException;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.time.Clock;
import java.time.Instant;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

@Service
public class JobService {

    private static final Logger log = LoggerFactory.getLogger(JobService.class);

    private final JobRepository jobs;
    private final JobEventRepository events;
    private final JobFileRepository files;
    private final SourceValidator sourceValidator;
    private final TransmissionClient transmission;
    private final DownloadedFileCleaner cleaner;
    private final AppProperties properties;
    private final Clock clock;

    public JobService(
            JobRepository jobs,
            JobEventRepository events,
            JobFileRepository files,
            SourceValidator sourceValidator,
            TransmissionClient transmission,
            DownloadedFileCleaner cleaner,
            AppProperties properties,
            Clock clock
    ) {
        this.jobs = jobs;
        this.events = events;
        this.files = files;
        this.sourceValidator = sourceValidator;
        this.transmission = transmission;
        this.cleaner = cleaner;
        this.properties = properties;
        this.clock = clock;
    }

    @Transactional
    public Job create(String rawSource, String title, Integer year) {
        SourceInfo source = sourceValidator.validate(rawSource);
        String normalisedTitle = normaliseTitle(title);
        validateYear(year);

        if (source.torrentHash() != null) {
            jobs.findActiveByTorrentHash(source.torrentHash()).ifPresent(existing -> {
                throw ApiException.conflict(
                        "This torrent is already tracked by job " + existing.id());
            });
        }

        Instant now = clock.instant();
        Job job = new Job(
                UUID.randomUUID().toString(),
                source.raw(),
                source.type(),
                source.redacted(),
                normalisedTitle,
                null,
                // A user-supplied year is an explicit override; keep it before the
                // torrent metadata is resolved so downloads/imports use it as-is.
                year,
                // A magnet hash is known up front. Persisting it immediately lets
                // the unique index reject a duplicate even before submission.
                source.torrentHash(),
                null,
                JobStatus.QUEUED,
                0,
                0,
                0,
                0,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                now,
                now,
                now,
                null,
                0);
        try {
            jobs.insert(job);
        } catch (DataAccessException e) {
            if (!isUniqueConstraint(e)) {
                throw e;
            }
            throw ApiException.conflict("This torrent is already tracked by another job");
        }
        events.append(job.id(), null, JobStatus.QUEUED, "job created", now);
        return job;
    }

    public Job get(String id) {
        return jobs.findById(id)
                .orElseThrow(() -> ApiException.notFound("Job not found: " + id));
    }

    public PageResponse<Job> list(JobStatus status, String query, int page, int size) {
        long total = jobs.count(status, query);
        List<Job> content = jobs.findPage(status, query, size, page * size);
        return PageResponse.of(content, page, size, total);
    }

    public List<JobEvent> events(String id) {
        get(id);
        return events.findByJobId(id);
    }

    public List<JobFileInfo> files(String id) {
        get(id);
        return files.findByJobId(id);
    }

    @Transactional
    public Job pause(String id) {
        Job job = get(id);
        if (job.status() == JobStatus.PAUSED) {
            return job;
        }
        Job paused = transition(job, JobStatus.PAUSED, "paused by user");
        if (job.torrentHash() != null) {
            try {
                transmission.stop(job.torrentHash());
            } catch (TransmissionException e) {
                log.warn("Could not stop torrent for job {}: {}", id, e.getMessage());
            }
        }
        return paused;
    }

    @Transactional
    public Job resume(String id) {
        Job job = get(id);
        if (job.status() != JobStatus.PAUSED) {
            throw ApiException.conflict("Only paused jobs can be resumed; job is " + job.status());
        }
        if (job.torrentHash() != null) {
            try {
                transmission.start(job.torrentHash());
                return transition(job, JobStatus.DOWNLOADING, "resumed by user");
            } catch (TransmissionException e) {
                log.warn("Could not restart torrent for job {}; it will be resubmitted", id);
            }
        }
        Instant now = clock.instant();
        Job queued = transition(job, JobStatus.QUEUED, "resumed by user");
        return persist(queued.withNextAttempt(now, now));
    }

    @Transactional
    public Job retry(String id) {
        Job job = get(id);
        if (job.status() != JobStatus.FAILED && job.status() != JobStatus.NEEDS_REVIEW) {
            throw ApiException.conflict("Only failed or review jobs can be retried; job is " + job.status());
        }
        Instant now = clock.instant();
        Job cleared = job.withFailure(null, null, now).withReview(null, now).withRetry(0, now, now);
        Job queued = transition(cleared, JobStatus.QUEUED, "manual retry");
        return persist(queued.withNextAttempt(now, now));
    }

    @Transactional
    public Job cancel(String id, boolean deleteFiles) {
        Job job = get(id);
        if (job.status() == JobStatus.CANCELLED) {
            return job;
        }
        if (job.status() == JobStatus.COMPLETED) {
            throw ApiException.conflict("Completed jobs cannot be cancelled");
        }
        Job cancelled = transition(job, JobStatus.CANCELLED, "cancelled by user");
        if (job.torrentHash() != null) {
            try {
                // Keep the data by default; the user may still want the files.
                transmission.remove(job.torrentHash(), false);
            } catch (TransmissionException e) {
                log.warn("Could not remove torrent for cancelled job {}: {}", id, e.getMessage());
            }
        }
        if (deleteFiles) {
            try {
                cleaner.deleteDownloadedFiles(job, files.findByJobId(job.id()));
            } catch (RuntimeException e) {
                log.warn("Could not fully clean downloaded files for job {}: {}", id, e.getMessage());
            }
        }
        return cancelled;
    }

    @Transactional
    public Job resolve(String id, String title, Integer year, Integer fileIndex) {
        Job job = get(id);
        if (job.status() != JobStatus.NEEDS_REVIEW) {
            throw ApiException.conflict("Only jobs needing review can be resolved; job is " + job.status());
        }
        String resolvedTitle = title == null || title.isBlank() ? job.resolvedTitle() : normaliseTitle(title);
        Integer resolvedYear = year != null ? year : job.resolvedYear();
        Integer selected = fileIndex != null ? fileIndex : job.selectedFileIndex();
        if (resolvedTitle == null && resolvedYear == null && selected == null) {
            throw ApiException.badRequest("Provide a title, year or file index to resolve the job");
        }
        validateYear(resolvedYear);
        if (resolvedTitle != null && resolvedTitle.isBlank()) {
            throw ApiException.badRequest("Title cannot be blank");
        }
        Job updated = persist(job.withSelection(resolvedTitle, resolvedYear, selected, clock.instant()));
        return transition(updated, JobStatus.READY_TO_IMPORT, "resolved by user");
    }

    @Transactional
    public Job requestImport(String id) {
        Job job = get(id);
        if (job.status() == JobStatus.IMPORTING) {
            return job;
        }
        if (job.status() != JobStatus.READY_TO_IMPORT) {
            throw ApiException.conflict("Only jobs ready to import can be imported; job is " + job.status());
        }
        return transition(job, JobStatus.IMPORTING, "import requested");
    }

    @Transactional
    public Job transition(Job job, JobStatus target, String reason) {
        JobStateMachine.requireTransition(job.status(), target);
        Instant now = clock.instant();
        Job next = job.withStatus(target, now);
        next = persist(next);
        events.append(job.id(), job.status(), target, Redactor.message(reason), now);
        return next;
    }

    @Transactional
    public Job save(Job job) {
        return persist(job);
    }

    @Transactional
    public Job markNeedsReview(Job job, String reason) {
        Job reviewed = job.withReview(Redactor.message(reason), clock.instant());
        if (reviewed.status() == JobStatus.NEEDS_REVIEW) {
            return persist(reviewed);
        }
        return transition(reviewed, JobStatus.NEEDS_REVIEW, reason);
    }

    @Transactional
    public Job markFailed(Job job, String code, String message) {
        Job failed = job.withFailure(code, Redactor.message(message), clock.instant());
        if (failed.status() == JobStatus.FAILED) {
            return persist(failed);
        }
        return transition(failed, JobStatus.FAILED, message);
    }

    @Transactional
    public Job complete(Job job, String libraryPath) {
        JobStateMachine.requireTransition(job.status(), JobStatus.COMPLETED);
        Instant now = clock.instant();
        Job completed = job.withCompleted(libraryPath, now);
        Job saved = persist(completed);
        events.append(job.id(), job.status(), JobStatus.COMPLETED, "imported into library", now);
        return saved;
    }

    private Job persist(Job job) {
        Job next = job.withVersion(job.version() + 1);
        if (!jobs.update(next, job.version())) {
            throw new JobUpdateConflictException(job.id());
        }
        return next;
    }

    /**
     * sqlite-jdbc reports constraint violations as uncategorized SQL errors, so
     * a plain {@code DataIntegrityViolationException} catch never matches.
     * Only a UNIQUE violation is turned into a conflict; other database errors
     * must keep propagating.
     */
    private static boolean isUniqueConstraint(DataAccessException e) {
        for (Throwable cause = e; cause != null; cause = cause.getCause()) {
            if (cause instanceof java.sql.SQLException sql && sql.getErrorCode() == 19) {
                return true;
            }
        }
        String message = e.getMessage();
        return message != null && message.contains("UNIQUE constraint failed");
    }

    private static String normaliseTitle(String title) {
        if (title == null || title.isBlank()) {
            return null;
        }
        String value = title.replaceAll("[\\p{Cntrl}]", " ").replaceAll("\\s+", " ").strip();
        if (value.length() > 150) {
            throw ApiException.badRequest("Title must be 150 characters or fewer");
        }
        return value;
    }

    private static void validateYear(Integer year) {
        if (year != null && (year < 1888 || year > 2100)) {
            throw ApiException.badRequest("Year must be between 1888 and 2100");
        }
    }

    public AppProperties properties() {
        return properties;
    }

    public JobStatus parseStatus(String value) {
        if (value == null || value.isBlank()) {
            return null;
        }
        try {
            return JobStatus.valueOf(value.strip().toUpperCase(Locale.ROOT));
        } catch (IllegalArgumentException e) {
            throw new ApiException(HttpStatus.BAD_REQUEST, "INVALID_STATUS",
                    "Unknown job status: " + value);
        }
    }
}
