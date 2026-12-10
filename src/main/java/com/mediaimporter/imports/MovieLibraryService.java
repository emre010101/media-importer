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
import com.mediaimporter.media.MediaType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.NoSuchFileException;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.nio.file.StandardOpenOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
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

    public synchronized List<String> previewDeletion(String id) {
        Job job = completedMovie(id);
        if (job.movieDeletedAt() != null) {
            return List.of();
        }
        try {
            return deletionFor(job).group().stream().map(Job::id).toList();
        } catch (IllegalArgumentException e) {
            throw ApiException.conflict("The imported movie path could not be verified");
        } catch (IOException e) {
            throw deletionIo(id, e);
        }
    }

    public synchronized Job deleteMovie(String id, int expectedJobs) {
        Job job = completedMovie(id);
        if (job.movieDeletedAt() != null) {
            return job;
        }

        try {
            Deletion deletion = deletionFor(job);
            if (deletion.group().size() != expectedJobs) {
                throw new ApiException(HttpStatus.CONFLICT, "MOVIE_DELETION_CHANGED",
                        "%d imports share this movie. Review the deletion again before confirming."
                                .formatted(deletion.group().size()));
            }
            if (!directoryExists(movies)) {
                throw new IOException("Library root is missing");
            }
            Path video = deletion.video();
            Job owner = deletion.stagedOwner();
            if (owner == null) {
                PathSafety.resolveWithin(movies, movies.relativize(video).toString());
                if (directoryExists(video.getParent())) {
                    owner = verifiedOwner(deletion);
                    if (!directoryExists(deletion.trash())) {
                        Files.createDirectory(deletion.trash());
                    }
                    writeMembership(deletion.trash(), owner, deletion.group());
                    Files.move(video.getParent(), stagedPath(deletion.trash(), owner), StandardCopyOption.ATOMIC_MOVE);
                }
            }
            Path staged = owner == null ? null : stagedPath(deletion.trash(), owner);
            if (staged != null) {
                for (String name : inspect(staged, owner, expectedFiles(owner, video))) {
                    Files.deleteIfExists(staged.resolve(name));
                }
                Files.deleteIfExists(staged.resolve(LibraryOwnership.MARKER));
            }

            Job deleted = jobs.markMoviesDeleted(deletion.group()).stream()
                    .filter(imported -> imported.id().equals(id)).findFirst().orElseThrow();
            if (staged != null) {
                removeEmptyStaging(staged, membershipPath(deletion.trash(), owner));
            }
            notifyLibraryChanged();
            return deleted;
        } catch (IllegalArgumentException | MediaPlanningException e) {
            throw ApiException.conflict("The imported movie path or file list could not be verified");
        } catch (AtomicMoveNotSupportedException e) {
            throw ApiException.conflict("The library filesystem does not support a safe movie deletion");
        } catch (IOException e) {
            throw deletionIo(id, e);
        }
    }

    private Job completedMovie(String id) {
        Job job = jobs.get(id);
        if (job.mediaType() != MediaType.MOVIE || job.status() != JobStatus.COMPLETED || job.libraryPath() == null) {
            throw ApiException.conflict("Only a completed job with a library path can be deleted");
        }
        return job;
    }

    private Deletion deletionFor(Job requested) throws IOException {
        Path video = storedVideo(requested);
        Path trash = PathSafety.resolveWithin(movies, TRASH);
        List<Job> referencing = repository.findImportedMoviesAt(requested.libraryPath());
        for (Job job : referencing) {
            if (!directoryExists(stagedPath(trash, job))) {
                continue;
            }
            Path membersFile = membershipPath(trash, job);
            var members = new HashSet<>(Files.notExists(membersFile, LinkOption.NOFOLLOW_LINKS)
                    ? List.of(job.id()) : Files.readAllLines(membersFile));
            if (!members.contains(requested.id())) {
                throw ApiException.conflict("Finish the earlier deletion for this movie path first");
            }
            List<Job> stagedGroup = referencing.stream().filter(imported -> members.contains(imported.id())).toList();
            if (!members.contains(job.id()) || stagedGroup.size() != members.size()) {
                throw ApiException.conflict("The staged movie deletion does not match the recorded imports");
            }
            // A newer movie can occupy the same live path after the atomic move.
            return new Deletion(video, trash, stagedGroup, job);
        }
        return new Deletion(video, trash, referencing, null);
    }

    private Job verifiedOwner(Deletion deletion) throws IOException {
        Path directory = deletion.video().getParent();
        if (!Files.notExists(directory.resolve(LibraryOwnership.MARKER), LinkOption.NOFOLLOW_LINKS)) {
            for (Job job : deletion.group()) {
                if (LibraryOwnership.belongsTo(directory, job.id())) {
                    inspect(directory, job, expectedFiles(job, deletion.video()));
                    return job;
                }
            }
            throw ApiException.conflict("The movie folder belongs to a different import");
        }

        // Legacy imports have no marker. Require the complete set of present files
        // to match a single recorded import rather than combining multiple plans.
        for (Job job : deletion.group()) {
            try {
                inspect(directory, job, expectedFiles(job, deletion.video()));
                return job;
            } catch (ApiException | MediaPlanningException e) {
                if (deletion.group().size() == 1) {
                    throw e;
                }
            }
        }
        throw ApiException.conflict("The movie folder contains files that differ from every recorded import");
    }

    private static Path stagedPath(Path trash, Job job) {
        return PathSafety.resolveWithin(trash, job.id());
    }

    private static Path membershipPath(Path trash, Job job) {
        return PathSafety.resolveWithin(trash, job.id() + ".jobs");
    }

    private static void writeMembership(Path trash, Job owner, List<Job> group) throws IOException {
        Path journal = membershipPath(trash, owner);
        Path temporary = Files.createTempFile(trash, ".movie-deletion-", ".tmp");
        try {
            Files.write(temporary, group.stream().map(Job::id).toList());
            try (FileChannel channel = FileChannel.open(temporary, StandardOpenOption.WRITE)) {
                channel.force(true);
            }
            Files.move(temporary, journal, StandardCopyOption.ATOMIC_MOVE, StandardCopyOption.REPLACE_EXISTING);
        } finally {
            Files.deleteIfExists(temporary);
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

    private List<String> inspect(Path directory, Job job, Map<String, Long> expected)
            throws IOException {
        Path owner = directory.resolve(LibraryOwnership.MARKER);
        if (!Files.notExists(owner, LinkOption.NOFOLLOW_LINKS)) {
            if (!LibraryOwnership.belongsTo(directory, job.id())) {
                throw ApiException.conflict("The movie folder belongs to a different import");
            }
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

    private void removeEmptyStaging(Path staged, Path journal) {
        try {
            Files.deleteIfExists(staged);
            Files.deleteIfExists(journal);
        } catch (IOException e) {
            log.debug("Could not remove empty movie staging directory");
        }
    }

    private static ApiException deletionIo(String id, IOException e) {
        log.warn("Could not finish movie deletion for job {} ({})", id, e.getClass().getSimpleName());
        return new ApiException(HttpStatus.INTERNAL_SERVER_ERROR, "MOVIE_DELETE_IO",
                "Could not access the movie for deletion. Check library access and retry.");
    }

    private record Deletion(Path video, Path trash, List<Job> group, Job stagedOwner) {
    }

    private void notifyLibraryChanged() {
        try {
            jellyfinScans.requestAutoScan();
        } catch (RuntimeException e) {
            log.debug("Could not queue a Jellyfin scan after movie deletion");
        }
    }
}
