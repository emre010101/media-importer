package com.mediaimporter.imports;

import com.mediaimporter.common.PathSafety;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.JobUpdateConflictException;
import com.mediaimporter.media.MediaNaming;
import com.mediaimporter.media.MediaPlan;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaPlanningException;
import com.mediaimporter.transmission.TorrentFileMapper;
import com.mediaimporter.transmission.TorrentInfo;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

@Service
public class VerificationService {

    private static final Logger log = LoggerFactory.getLogger(VerificationService.class);

    private final AppProperties properties;
    private final JobService jobs;
    private final JobFileRepository fileRepository;
    private final MediaPlanner planner;
    private final TransmissionClient transmission;

    public VerificationService(
            AppProperties properties,
            JobService jobs,
            JobFileRepository fileRepository,
            MediaPlanner planner,
            TransmissionClient transmission
    ) {
        this.properties = properties;
        this.jobs = jobs;
        this.fileRepository = fileRepository;
        this.planner = planner;
        this.transmission = transmission;
    }

    /**
     * Verifies a completed torrent and moves it to READY_TO_IMPORT (or
     * NEEDS_REVIEW with an explicit reason).
     */
    public Job verify(Job job, TorrentInfo torrent) {
        if (torrent == null) {
            return jobs.markNeedsReview(job, "Torrent is no longer present in Transmission");
        }
        if (!torrent.complete()) {
            if (job.status() == JobStatus.VERIFYING) {
                return jobs.transition(job, JobStatus.DOWNLOADING, "torrent is not complete");
            }
            return job;
        }
        if (torrent.status() != 0) {
            if (job.torrentHash() == null) {
                return jobs.markNeedsReview(job,
                        "Torrent is active but no torrent hash is recorded");
            }
            try {
                if (!transmission.ensureStopped(job.torrentHash(),
                        properties.download().stopTimeout())) {
                    return jobs.markNeedsReview(job,
                            "Could not confirm the torrent stopped before verification");
                }
            } catch (TransmissionException e) {
                return jobs.markNeedsReview(job,
                        "Could not stop the torrent before verification: " + e.getMessage());
            }
        }

        List<JobFileInfo> files = TorrentFileMapper.toJobFiles(job.id(), torrent);
        fileRepository.replaceAll(job.id(), files);

        Path completed = properties.media().completedDir().toAbsolutePath().normalize();
        for (JobFileInfo file : files) {
            if (!file.wanted()) {
                continue;
            }
            try {
                Path path = PathSafety.resolveWithin(completed, file.path());
                if (Files.isSymbolicLink(path)) {
                    return jobs.markNeedsReview(job, "Downloaded file is a symbolic link: " + file.path());
                }
                if (!Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                    return jobs.markNeedsReview(job, "Downloaded file is missing: " + file.path());
                }
                long actual = Files.size(path);
                if (actual != file.size()) {
                    return jobs.markNeedsReview(job,
                            "Downloaded file size mismatch for " + file.path());
                }
            } catch (IllegalArgumentException e) {
                return jobs.markNeedsReview(job, "Unsafe download path: " + e.getMessage());
            } catch (java.io.IOException e) {
                return jobs.markNeedsReview(job, "Could not inspect downloaded file: " + file.path());
            }
        }

        MediaPlan plan;
        try {
            String explicitTitle = job.resolvedTitle() != null ? job.resolvedTitle() : job.titleHint();
            plan = planner.plan(torrent.name(), files, explicitTitle, job.resolvedYear(),
                    job.selectedFileIndex());
        } catch (MediaPlanningException e) {
            return jobs.markNeedsReview(job, e.getMessage());
        }

        Path targetDirectory = com.mediaimporter.common.PathSafety.resolveWithin(
                properties.media().moviesDir().toAbsolutePath().normalize(), plan.directoryName());
        Path targetVideo = targetDirectory.resolve(
                plan.fileNameBase() + "." + plan.videoExtension());

        Job selected = job.withSelection(plan.title(), plan.year(), plan.selectedFileIndex(),
                java.time.Instant.now());
        selected = jobs.save(selected);
        selected = jobs.save(selected.withPaths(targetVideo.toString(), null, java.time.Instant.now()));

        log.info("Verified job {}: {} file(s), selected {}", job.id(), files.size(),
                plan.selectedFileIndex());
        return jobs.transition(selected, JobStatus.READY_TO_IMPORT, "download verified");
    }
}
