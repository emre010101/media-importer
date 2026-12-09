package com.mediaimporter.imports;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.JobUpdateConflictException;
import com.mediaimporter.media.MediaPlan;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaPlanningException;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.time.Clock;
import java.util.List;

@Component
public class ImportCoordinator {

    private static final Logger log = LoggerFactory.getLogger(ImportCoordinator.class);

    private final JobRepository jobs;
    private final JobFileRepository fileRepository;
    private final JobService jobService;
    private final MediaPlanner planner;
    private final FileImporter importer;
    private final DownloadedFileCleaner cleaner;
    private final TransmissionClient transmission;
    private final AppProperties properties;
    private final Clock clock;

    public ImportCoordinator(
            JobRepository jobs,
            JobFileRepository fileRepository,
            JobService jobService,
            MediaPlanner planner,
            FileImporter importer,
            DownloadedFileCleaner cleaner,
            TransmissionClient transmission,
            AppProperties properties,
            Clock clock
    ) {
        this.jobs = jobs;
        this.fileRepository = fileRepository;
        this.jobService = jobService;
        this.planner = planner;
        this.importer = importer;
        this.cleaner = cleaner;
        this.transmission = transmission;
        this.properties = properties;
        this.clock = clock;
    }

    @Scheduled(
            fixedDelayString = "${app.imports.poll-interval:5s}",
            initialDelayString = "${app.imports.initial-delay:2s}")
    public void tick() {
        try {
            if (properties.imports().autoEnabled()) {
                claimReadyJobs();
            }
            processImporting();
        } catch (RuntimeException e) {
            log.error("Unexpected failure in import scheduler", e);
        }
    }

    private void claimReadyJobs() {
        int limit = Math.max(1, properties.imports().maxConcurrent());
        int inFlight = jobs.countByStatus(JobStatus.IMPORTING);
        int slots = limit - inFlight;
        if (slots <= 0) {
            return;
        }
        for (Job job : jobs.findByStatuses(List.of(JobStatus.READY_TO_IMPORT), slots)) {
            try {
                jobService.transition(job, JobStatus.IMPORTING, "automatic import");
            } catch (JobUpdateConflictException | com.mediaimporter.job.InvalidTransitionException e) {
                log.debug("Could not claim ready job {}", job.id());
            }
        }
    }

    private void processImporting() {
        int slots = Math.max(1, properties.imports().maxConcurrent());
        for (Job job : jobs.findByStatuses(List.of(JobStatus.IMPORTING), slots)) {
            process(job);
        }
    }

    private void process(Job job) {
        try {
            if (adoptExisting(job)) {
                return;
            }
            List<JobFileInfo> files = fileRepository.findByJobId(job.id());
            if (files.isEmpty()) {
                jobService.markNeedsReview(job, "No verified file list is stored for this job");
                return;
            }
            MediaPlan plan = planner.plan(
                    job.torrentName(),
                    files,
                    job.resolvedTitle() != null ? job.resolvedTitle() : job.titleHint(),
                    job.resolvedYear(),
                    job.selectedFileIndex());

            Job prepared = jobService.save(job.withSelection(
                    plan.title(), plan.year(), plan.selectedFileIndex(), clock.instant()));
            Path targetVideo = properties.media().moviesDir().toAbsolutePath().normalize()
                    .resolve(plan.directoryName())
                    .resolve(plan.fileNameBase() + "." + plan.videoExtension());
            prepared = jobService.save(prepared.withPaths(targetVideo.toString(), null, clock.instant()));

            ImportResult result = importer.importPlan(prepared, plan, files);
            jobService.complete(prepared, result.libraryPath());

            // Remove the rest of the torrent data (samples, NFOs, extra files)
            // only after the complete movie directory is safely published.
            try {
                cleaner.deleteDownloadedFiles(prepared, files);
            } catch (RuntimeException e) {
                log.warn("Imported job {} but could not fully remove its download data: {}",
                        job.id(), e.getMessage());
            }

            if (prepared.torrentHash() != null) {
                try {
                    transmission.remove(prepared.torrentHash(), false);
                } catch (TransmissionException e) {
                    log.warn("Imported job {} but could not remove its torrent: {}",
                            job.id(), e.getMessage());
                }
            }
        } catch (MediaPlanningException | ImportConflictException e) {
            log.info("Job {} needs review: {}", job.id(), e.getMessage());
            safeReview(job, e.getMessage());
        } catch (IOException e) {
            log.warn("Import I/O failure for job {}: {}", job.id(), e.getMessage());
            safeFail(job, "IMPORT_IO", e.getMessage() == null ? "Import failed" : e.getMessage());
        } catch (JobUpdateConflictException e) {
            log.debug("Import update conflict for job {}", job.id());
        } catch (RuntimeException e) {
            log.error("Unexpected import failure for job {}", job.id(), e);
            safeFail(job, "IMPORT_ERROR", "Unexpected error while importing the movie");
        }
    }

    /**
     * If the application crashed after publishing the movie but before the
     * database commit, recognise the already-imported file instead of
     * overwriting or duplicating it.
     */
    private boolean adoptExisting(Job job) {
        if (job.targetPath() == null) {
            return false;
        }
        Path target;
        try {
            target = Path.of(job.targetPath());
        } catch (RuntimeException e) {
            return false;
        }
        Path movies = properties.media().moviesDir().toAbsolutePath().normalize();
        Path normalised = target.toAbsolutePath().normalize();
        if (!normalised.startsWith(movies) || !Files.isRegularFile(normalised, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        List<JobFileInfo> files = fileRepository.findByJobId(job.id());
        Long expected = files.stream()
                .filter(file -> job.selectedFileIndex() != null
                        && file.fileIndex() == job.selectedFileIndex())
                .map(JobFileInfo::size)
                .findFirst()
                .orElse(null);
        try {
            if (expected != null && Files.size(normalised) == expected) {
                log.info("Adopting already-imported file for job {}", job.id());
                jobService.complete(job, normalised.toString());
                return true;
            }
        } catch (IOException e) {
            log.warn("Could not inspect existing library file for job {}: {}", job.id(), e.getMessage());
        }
        return false;
    }

    private void safeReview(Job job, String reason) {
        try {
            jobService.markNeedsReview(job, reason);
        } catch (RuntimeException e) {
            log.warn("Could not mark job {} as needing review: {}", job.id(), e.getMessage());
        }
    }

    private void safeFail(Job job, String code, String message) {
        try {
            jobService.markFailed(job, code, message);
        } catch (RuntimeException e) {
            log.warn("Could not mark job {} as failed: {}", job.id(), e.getMessage());
        }
    }
}
