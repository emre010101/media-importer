package com.mediaimporter;

import com.mediaimporter.api.JobController;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.imports.FileImporter;
import com.mediaimporter.imports.ImportCoordinator;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.system.SystemStatusService;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNotEquals;
import static org.junit.jupiter.api.Assertions.assertNotNull;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;
import static org.junit.jupiter.api.Assumptions.assumeTrue;

@SpringBootTest(
        webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT,
        properties = {
                "app.scheduler.enabled=false",
                "app.transmission.configure-session=false",
                "spring.main.banner-mode=off",
                "logging.level.root=WARN"
        })
class ApplicationContextTest {

    @TempDir
    static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        Path media = temp.resolve("media");
        registry.add("app.database-path", () -> temp.resolve("db/app.db").toString());
        registry.add("app.media.root", () -> media.toString());
        registry.add("app.media.incomplete-dir", () -> media.resolve("downloads/incomplete").toString());
        registry.add("app.media.completed-dir", () -> media.resolve("downloads/completed").toString());
        registry.add("app.media.movies-dir", () -> media.resolve("movies").toString());
    }

    @Autowired
    private JobService jobs;

    @Autowired
    private SystemStatusService status;

    @Autowired
    private JobController api;

    @Autowired
    private JobFileRepository files;

    @Autowired
    private MediaPlanner planner;

    @Autowired
    private FileImporter importer;

    @Autowired
    private ImportCoordinator importCoordinator;

    @LocalServerPort
    private int port;

    @Test
    void startsTheFullApplicationAndPersistsAJob() {
        Job job = jobs.create("magnet:?xt=urn:btih:" + "c".repeat(40), "The Matrix", 1999);

        assertEquals(JobStatus.QUEUED, job.status());
        assertEquals(1999, job.resolvedYear());
        assertTrue(job.sourceRedacted().contains("c".repeat(40)));
        assertEquals(1, jobs.list(List.of(), "The Matrix", null, 0, 20).totalElements());
        assertEquals(1, jobs.events(job.id()).size());
        assertEquals("DEGRADED", status.status().status());

        Job paused = jobs.pause(job.id());
        assertEquals(JobStatus.PAUSED, paused.status());
        Job resumed = jobs.resume(job.id());
        assertEquals(JobStatus.QUEUED, resumed.status());
    }

    @Test
    void deletesThePublishedFilesAndQueuesAgainFromTheOriginalMagnet() throws IOException {
        String source = "magnet:?xt=urn:btih:" + "a".repeat(40) + "&dn=Feature&tr=http%3A%2F%2Ftracker.test";
        Job job = prepareMovie(source, "Feature");
        Path movie = Path.of(job.targetPath());
        Path download = temp.resolve("media/downloads/completed/Feature (2020).mkv");
        Files.writeString(download, "movie");
        Path subtitles = Files.writeString(download.resolveSibling("Feature (2020).en.srt"), "sub");
        var movieFiles = List.of(
                new JobFileInfo(job.id(), 0, download.getFileName().toString(), 5, 5, true, true),
                new JobFileInfo(job.id(), 1, subtitles.getFileName().toString(), 3, 3, true, false));
        files.replaceAll(job.id(), movieFiles);
        var plan = planner.plan(job.torrentName(), movieFiles, "Feature", 2020, 0);
        importer.importPlan(job, plan, movieFiles);
        jobs.complete(job, movie.toString());
        assertTrue(Files.isRegularFile(movie.resolveSibling("Feature (2020).en.srt")));

        assertThrows(ApiException.class, () -> api.redownload(job.id()));
        assertEquals(1, api.list(null, "Feature", false, 0, 20).totalElements());
        var deleted = api.deleteMovie(job.id());
        assertEquals(JobStatus.COMPLETED, deleted.status());
        assertNotNull(deleted.movieDeletedAt());
        assertFalse(Files.exists(movie.getParent()));
        assertEquals(deleted.movieDeletedAt(), api.deleteMovie(job.id()).movieDeletedAt());
        assertEquals(0, api.list(null, "Feature", false, 0, 20).totalElements());
        assertEquals(job.id(), api.list(null, "Feature", true, 0, 20).content().getFirst().id());
        assertEquals("imported movie deleted", jobs.events(job.id()).getLast().reason());

        var response = api.redownload(job.id());
        assertEquals(202, response.getStatusCode().value());
        var queued = response.getBody();
        assertNotNull(queued);
        assertNotEquals(job.id(), queued.id());
        assertEquals(source, jobs.get(queued.id()).source());
        assertFalse(queued.source().contains("tracker.test"));
        assertEquals(0, queued.selectedFileIndex());
        assertEquals(2020, queued.year());
        assertEquals(JobStatus.QUEUED, queued.status());
        assertThrows(ApiException.class, () -> api.redownload(job.id()));
    }

    @Test
    void refusesToDeleteUntrackedFilesThenRetriesAnInterruptedLegacyDeletion() throws IOException {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + "b".repeat(40), "Legacy");
        Path movie = Path.of(job.targetPath());
        Path folder = Files.createDirectory(movie.getParent());
        Files.writeString(movie, "movie");
        Path extra = Files.writeString(folder.resolve("personal.txt"), "keep");
        jobs.complete(job, movie.toString());

        assertEquals(409, assertThrows(ApiException.class, () -> api.deleteMovie(job.id())).status().value());
        assertEquals("keep", Files.readString(extra));
        assertTrue(Files.exists(movie));
        Files.delete(extra);

        // Simulate interruption after the atomic move, with a new movie at the old location.
        Path trash = Files.createDirectories(folder.getParent().resolve(".media-importer-trash"));
        Files.move(folder, trash.resolve(job.id()), StandardCopyOption.ATOMIC_MOVE);
        Files.createDirectory(folder);
        Files.writeString(movie, "new movie");
        assertNotNull(api.deleteMovie(job.id()).movieDeletedAt());
        assertFalse(Files.exists(trash.resolve(job.id())));
        assertEquals("new movie", Files.readString(movie));
    }

    @Test
    void doesNotAdoptAnUnownedMovieWithTheSameSize() throws IOException {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + "d".repeat(40), "Conflict");
        Path movie = Path.of(job.targetPath());
        Files.createDirectory(movie.getParent());
        Files.writeString(movie, "other");

        importCoordinator.tick();

        assertEquals(JobStatus.NEEDS_REVIEW, jobs.get(job.id()).status());
        assertEquals("other", Files.readString(movie));
    }

    @Test
    void recoversPublishedMovieWithItsOwnershipMarker() throws IOException {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + "e".repeat(40), "Interrupted");
        Path video = temp.resolve("media/downloads/completed/Interrupted (2020).mkv");
        Files.writeString(video, "movie");
        var movieFiles = files.findByJobId(job.id());
        importer.importPlan(job, planner.plan(job.torrentName(), movieFiles, "Interrupted", 2020, 0), movieFiles);

        importCoordinator.tick();

        assertEquals(JobStatus.COMPLETED, jobs.get(job.id()).status());
        assertEquals(job.targetPath(), jobs.get(job.id()).libraryPath());
    }

    @Test
    void preservesASavedTorrentUrlAndRejectsDuplicateActiveRequests() throws IOException, InterruptedException {
        String source = "https://example.test/download/movie.torrent?token=private";
        Job job = prepareMovie(source, "URL release");
        jobs.complete(job, job.targetPath());
        String path = "/api/v1/jobs/" + job.id();
        try (HttpClient http = HttpClient.newHttpClient()) {
            var deleted = http.send(request(path + "/movie").DELETE().build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, deleted.statusCode());
            assertNotNull(jobs.get(job.id()).movieDeletedAt());
            var request = request(path + "/redownload").POST(HttpRequest.BodyPublishers.noBody()).build();
            var queued = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(202, queued.statusCode());
            String location = queued.headers().firstValue("location").orElseThrow();
            Job newJob = jobs.get(location.substring(location.lastIndexOf('/') + 1));
            assertEquals(source, newJob.source());
            assertEquals("https://example.test/<redacted>", newJob.sourceRedacted());
            assertFalse(queued.body().contains("token=private"));
            assertNull(newJob.selectedFileIndex());
            assertEquals(409, http.send(request, HttpResponse.BodyHandlers.discarding()).statusCode());
        }
    }

    @Test
    void refusesToFollowALibrarySymlinkOnDeletion() throws IOException {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + "f".repeat(40), "Linked");
        Path movie = Path.of(job.targetPath());
        Path other = Files.createDirectory(temp.resolve("outside-library"));
        Path original = Files.writeString(other.resolve(movie.getFileName()), "movie");
        try {
            Files.createSymbolicLink(movie.getParent(), other);
        } catch (IOException | UnsupportedOperationException e) {
            assumeTrue(false, "This filesystem does not permit symbolic link creation");
        }
        jobs.complete(job, movie.toString());

        assertEquals(409, assertThrows(ApiException.class, () -> api.deleteMovie(job.id())).status().value());
        assertEquals("movie", Files.readString(original));
        assertNull(jobs.get(job.id()).movieDeletedAt());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    private Job prepareMovie(String source, String title) {
        Job job = jobs.create(source, title, 2020);
        job = jobs.transition(job, JobStatus.SUBMITTING, "test");
        job = jobs.transition(job, JobStatus.DOWNLOADING, "test");
        job = jobs.transition(job, JobStatus.VERIFYING, "test");
        job = jobs.transition(job, JobStatus.READY_TO_IMPORT, "test");
        job = jobs.requestImport(job.id());
        String name = title + " (2020).mkv";
        files.replaceAll(job.id(), List.of(new JobFileInfo(job.id(), 0, name, 5, 5, true, true)));
        Path target = temp.resolve("media/movies").resolve(title + " (2020)").resolve(name);
        return jobs.save(job.withSelection(title, 2020, 0, Instant.now())
                .withPaths(target.toString(), null, Instant.now()));
    }
}
