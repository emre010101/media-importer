package com.mediaimporter.imports;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.common.PathSafety;
import com.mediaimporter.jellyfin.JellyfinScanCoordinator;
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
import com.mediaimporter.media.MediaType;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import com.mediaimporter.transmission.TorrentFileMapper;
import com.mediaimporter.transmission.TorrentInfo;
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
    private final JellyfinScanCoordinator jellyfinScans;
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
            JellyfinScanCoordinator jellyfinScans,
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
        this.jellyfinScans = jellyfinScans;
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
        Job prepared = job;
        boolean published = false;
        try {
            boolean tv = job.mediaType() == MediaType.TV;
            Path recovered = tv ? null : publishedMovie(job);
            if (recovered != null) {
                published = true;
                finish(job, recovered.toString(), fileRepository.findByJobId(job.id()));
                return;
            }
            List<JobFileInfo> files = fileRepository.findByJobId(job.id());
            if (files.isEmpty()) {
                files = refreshFilesFromTransmission(job);
                if (files.isEmpty()) {
                    jobService.markNeedsReview(job, "No verified file list is stored for this job");
                    return;
                }
                log.info("Re-fetched {} file(s) from Transmission for job {}", files.size(), job.id());
            }
            List<MediaPlan> plans = planner.plan(job, files);
            MediaPlan plan = plans.getFirst();

            Integer selectedFileIndex = tv ? job.selectedFileIndex() : Integer.valueOf(plan.selectedFileIndex());
            prepared = jobService.save(job.withSelection(
                    plan.title(), plan.year(), selectedFileIndex, clock.instant()));
            Path library = tv ? properties.media().showsDir() : properties.media().moviesDir();
            Path targetVideo = library.toAbsolutePath().normalize()
                    .resolve(plan.directoryName())
                    .resolve(plan.videoName());
            prepared = jobService.save(prepared.withPaths(targetVideo.toString(), null, clock.instant()));

            String libraryPath = tv
                    ? importer.importEpisodes(prepared, plans, files)
                    : importer.importPlan(prepared, plan, files).libraryPath();
            published = true;
            finish(prepared, libraryPath, files);
            if (tv) {
                importer.clearEpisodeStaging(prepared);
            }
        } catch (MediaPlanningException | ImportConflictException | IllegalArgumentException e) {
            log.info("Job {} needs review: {}", job.id(), e.getMessage());
            safeReview(prepared, e.getMessage());
        } catch (IOException e) {
            log.warn("Import I/O failure for job {}: {}", job.id(), e.getMessage());
            safeFail(prepared, "IMPORT_IO", "Could not read or write the library files");
        } catch (JobUpdateConflictException e) {
            log.debug("Import update conflict for job {}", job.id());
        } catch (RuntimeException e) {
            log.error("Unexpected import failure for job {}", job.id(), e);
            // Leave published work in IMPORTING so the next pass can recover a failed commit.
            if (!published) {
                safeFail(prepared, "IMPORT_ERROR", "Unexpected error while importing the media");
            }
        }
    }

    private void finish(Job job, String libraryPath, List<JobFileInfo> files) {
        // Keep the active hash reserved until cleanup finishes.
        try {
            cleaner.deleteDownloadedFiles(job, files);
        } catch (RuntimeException e) {
            log.warn("Imported job {} but could not fully remove its download data", job.id());
        }
        if (job.torrentHash() != null) {
            try {
                transmission.remove(job.torrentHash(), false);
            } catch (TransmissionException e) {
                log.warn("Imported job {} but could not remove its torrent", job.id());
            }
        }
        jobService.complete(job, libraryPath);
        notifyLibraryChanged();
    }

    /**
     * If the application crashed after publishing the movie but before the
     * database commit, recognise the already-imported file instead of
     * overwriting or duplicating it.
     */
    private Path publishedMovie(Job job) throws IOException {
        if (job.targetPath() == null) {
            return null;
        }
        Path target;
        try {
            target = Path.of(job.targetPath());
        } catch (RuntimeException e) {
            return null;
        }
        Path movies = properties.media().moviesDir().toAbsolutePath().normalize();
        if (!target.isAbsolute() || !target.equals(target.normalize())
                || !PathSafety.isWithin(movies, target) || movies.relativize(target).getNameCount() != 2) {
            return null;
        }
        Path safe = PathSafety.resolveWithin(movies, movies.relativize(target).toString());
        if (!Files.isRegularFile(safe, LinkOption.NOFOLLOW_LINKS)
                || !LibraryOwnership.belongsTo(safe.getParent(), job.id())) {
            return null;
        }
        List<JobFileInfo> files = fileRepository.findByJobId(job.id());
        Long expected = files.stream()
                .filter(file -> job.selectedFileIndex() != null
                        && file.fileIndex() == job.selectedFileIndex())
                .map(JobFileInfo::size)
                .findFirst()
                .orElse(null);
        if (expected == null || Files.size(safe) != expected) {
            throw new ImportConflictException("Published movie does not match the verified download");
        }
        log.info("Recovering published movie for job {}", job.id());
        return safe;
    }

    /**
     * Best-effort: Jellyfin is optional, so an import must still succeed when the
     * scan request cannot be queued.
     */
    private void notifyLibraryChanged() {
        try {
            jellyfinScans.requestAutoScan();
        } catch (RuntimeException e) {
            log.debug("Could not queue a Jellyfin scan after import: {}", e.getMessage());
        }
    }

    /**
     * Re-fetches the file list for a job's torrent from Transmission. Used when
     * the stored {@code job_files} row is missing or empty, for example after a
     * restart cleared transient state or the file list was never persisted.
     * Returns an empty list when Transmission no longer knows about the torrent
     * or reports no files.
     */
    private List<JobFileInfo> refreshFilesFromTransmission(Job job) {
        if (job.torrentHash() == null) {
            return List.of();
        }
        try {
            List<TorrentInfo> torrents =
                    transmission.getTorrents(List.of(job.torrentHash()));
            if (torrents.isEmpty()) {
                log.debug("Torrent {} not found in Transmission for job {}",
                        job.torrentHash(), job.id());
                return List.of();
            }
            TorrentInfo torrent = torrents.get(0);
            if (torrent.files() == null || torrent.files().isEmpty()) {
                log.debug("Torrent {} has no files for job {}", job.torrentHash(), job.id());
                return List.of();
            }
            List<JobFileInfo> files = TorrentFileMapper.toJobFiles(job.id(), torrent);
            fileRepository.replaceAll(job.id(), files);
            return files;
        } catch (TransmissionException e) {
            log.warn("Could not re-fetch file list from Transmission for job {}: {}",
                    job.id(), e.getMessage());
            return List.of();
        }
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
