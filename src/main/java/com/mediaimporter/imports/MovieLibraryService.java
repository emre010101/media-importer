package com.mediaimporter.imports;

import com.mediaimporter.common.ApiException;
import com.mediaimporter.common.PathSafety;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.jellyfin.JellyfinScanCoordinator;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.media.MediaPlan;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaPlanningException;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

@Service
public class MovieLibraryService {
    private static final Logger log = LoggerFactory.getLogger(MovieLibraryService.class);
    private static final String TRASH = ".media-importer-trash";

    private final JobService jobs;
    private final JobRepository repository;
    private final JobFileRepository files;
    private final MediaPlanner planner;
    private final JellyfinScanCoordinator jellyfinScans;
    private final Path movies;

    public MovieLibraryService(JobService jobs, JobRepository repository, JobFileRepository files,
                               MediaPlanner planner, JellyfinScanCoordinator jellyfinScans, AppProperties properties) {
        this.jobs = jobs;
        this.repository = repository;
        this.files = files;
        this.planner = planner;
        this.jellyfinScans = jellyfinScans;
        this.movies = properties.media().moviesDir().toAbsolutePath().normalize();
    }

    public synchronized Job deleteMovie(String id) {
        Job job = jobs.get(id);
        if (job.status() != JobStatus.COMPLETED || job.libraryPath() == null) {
            throw ApiException.conflict("Only a completed job with a library path can be deleted");
        }
        if (job.movieDeletedAt() != null) {
            return job;
        }

        try {
            Path video = storedVideo(job);
            if (!directoryExists(movies)) {
                throw new IOException("Library root is missing");
            }
            Path trash = PathSafety.resolveWithin(movies, TRASH);
            Path staged = PathSafety.resolveWithin(trash, job.id());
            boolean stagedExists = directoryExists(staged);
            if (!stagedExists) {
                PathSafety.resolveWithin(movies, movies.relativize(video).toString());
            }
            if (stagedExists || directoryExists(video.getParent())) {
                Map<String, Long> expected = expectedFiles(job, video);
                if (!stagedExists) {
                    inspect(video.getParent(), job, expected, false);
                    if (!directoryExists(trash)) {
                        Files.createDirectory(trash);
                    }
                    Files.move(video.getParent(), staged, StandardCopyOption.ATOMIC_MOVE);
                    stagedExists = true;
                }

                // Keep the staging directory until the database commits. A retry can
                // then finish the old deletion even if another movie now uses the path.
                for (String name : inspect(staged, job, expected, true)) {
                    Files.deleteIfExists(staged.resolve(name));
                }
                Files.deleteIfExists(staged.resolve(LibraryOwnership.MARKER));
            }

            Job deleted = jobs.markMovieDeleted(job);
            if (stagedExists) {
                removeEmptyStaging(staged);
            }
            notifyLibraryChanged();
            return deleted;
        } catch (IllegalArgumentException | MediaPlanningException e) {
            throw ApiException.conflict("The imported movie path or file list could not be verified");
        } catch (AtomicMoveNotSupportedException e) {
            throw ApiException.conflict("The library filesystem does not support a safe movie deletion");
        } catch (IOException e) {
            log.warn("Could not finish movie deletion for job {} ({})", id, e.getClass().getSimpleName());
            throw new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "MOVIE_DELETE_IO",
                    "Could not delete the movie. Check library access and retry the deletion.");
        }
    }

    private Path storedVideo(Job job) {
        Path video = Path.of(job.libraryPath());
        if (!video.isAbsolute() || !video.equals(video.normalize()) || !PathSafety.isWithin(movies, video)) {
            throw ApiException.conflict("The imported movie path is outside the configured library");
        }
        Path relative = movies.relativize(video);
        if (relative.getNameCount() != 2 || relative.getName(0).toString().startsWith(".")) {
            throw ApiException.conflict("The imported movie path does not identify a movie folder");
        }
        return video;
    }

    private Map<String, Long> expectedFiles(Job job, Path video) {
        List<JobFileInfo> fileList = files.findByJobId(job.id());
        MediaPlan plan = planner.plan(job.torrentName(), fileList, job.resolvedTitle(),
                job.resolvedYear(), job.selectedFileIndex());
        if (!movies.resolve(plan.directoryName()).resolve(plan.videoName()).equals(video)) {
            throw ApiException.conflict("The imported movie path no longer matches the recorded import");
        }
        Map<Integer, Long> sizes = new HashMap<>();
        for (JobFileInfo file : fileList) {
            sizes.put(file.fileIndex(), file.size());
        }
        Map<String, Long> expected = new HashMap<>();
        expected.put(plan.videoName(), sizes.get(plan.selectedFileIndex()));
        for (MediaPlan.SubtitleTarget subtitle : plan.subtitles()) {
            expected.put(plan.subtitleName(subtitle), sizes.get(subtitle.fileIndex()));
        }
        return expected;
    }

    private List<String> inspect(Path directory, Job job, Map<String, Long> expected, boolean staged)
            throws IOException {
        Path owner = directory.resolve(LibraryOwnership.MARKER);
        if (!Files.notExists(owner, LinkOption.NOFOLLOW_LINKS)) {
            if (!LibraryOwnership.belongsTo(directory, job.id())) {
                throw ApiException.conflict("The movie folder belongs to a different import");
            }
        } else if (!staged && repository.hasOtherLibraryOwner(job)) {
            throw ApiException.conflict("More than one import refers to this movie folder");
        }

        List<String> removable = new ArrayList<>();
        try (var entries = Files.newDirectoryStream(directory)) {
            for (Path entry : entries) {
                String name = entry.getFileName().toString();
                if (name.equals(LibraryOwnership.MARKER)) {
                    continue;
                }
                Long size = expected.get(name);
                BasicFileAttributes attributes = Files.readAttributes(
                        entry, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
                if (size == null || !attributes.isRegularFile() || attributes.size() != size) {
                    throw ApiException.conflict("The movie folder contains files that differ from the recorded import");
                }
                removable.add(name);
            }
        }
        return removable;
    }

    private static boolean directoryExists(Path path) throws IOException {
        try {
            BasicFileAttributes attributes = Files.readAttributes(
                    path, BasicFileAttributes.class, LinkOption.NOFOLLOW_LINKS);
            if (!attributes.isDirectory() || !path.toRealPath().equals(path.toRealPath(LinkOption.NOFOLLOW_LINKS))) {
                throw ApiException.conflict("The library path contains an unsafe directory");
            }
            return true;
        } catch (NoSuchFileException e) {
            return false;
        }
    }

    private void removeEmptyStaging(Path staged) {
        try {
            Files.deleteIfExists(staged);
        } catch (IOException e) {
            log.debug("Could not remove empty movie staging directory");
        }
    }

    private void notifyLibraryChanged() {
        try {
            jellyfinScans.requestAutoScan();
        } catch (RuntimeException e) {
            log.debug("Could not queue a Jellyfin scan after movie deletion");
        }
    }
}
