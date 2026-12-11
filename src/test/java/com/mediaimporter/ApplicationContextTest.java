package com.mediaimporter;

import com.mediaimporter.api.JobController;
import com.mediaimporter.catalog.CatalogMetadata;
import com.mediaimporter.catalog.CatalogService;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.imports.FileImporter;
import com.mediaimporter.imports.ImportCoordinator;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaType;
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
import java.time.LocalDate;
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
                "TMDB_READ_TOKEN=",
                "OMDB_API_KEY=",
                "PROWLARR_BASE_URL=",
                "PROWLARR_API_KEY=",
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
    private CatalogService catalog;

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
        assertEquals(1, jobs.list(List.of(), "The Matrix", null, null, 0, 20).totalElements());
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
        String catalogId = catalog.ownerOf(job.id());
        var metadata = new CatalogMetadata(MediaType.MOVIE, "Feature", 2020, 1001, "tt1111111",
                "A saved overview", List.of("Drama"), List.of(18), 106, "example.jpg",
                "abcdefghijk", new CatalogMetadata.Rating(8, 40L, "TMDB"), null);
        catalog.saveMetadata(metadata, catalogId, false);
        catalog.addViewing(catalogId, LocalDate.of(2026, 12, 1), "Cinema");
        catalog.journal(catalogId, new CatalogService.Journal(true, true, false, 8.5, "A private note"));
        assertTrue(catalog.detail(catalogId).title().available());
        assertTrue(Files.isRegularFile(movie.resolveSibling("Feature (2020).en.srt")));

        assertThrows(ApiException.class, () -> api.redownload(job.id()));
        assertEquals(1, api.list(null, "Feature", false, null, 0, 20).totalElements());
        var deleted = api.deleteMovie(job.id(), 1);
        assertEquals(JobStatus.COMPLETED, deleted.status());
        assertNotNull(deleted.movieDeletedAt());
        assertFalse(Files.exists(movie.getParent()));
        assertEquals(deleted.movieDeletedAt(), api.deleteMovie(job.id(), 1).movieDeletedAt());
        assertEquals(0, api.list(null, "Feature", false, null, 0, 20).totalElements());
        assertEquals(job.id(), api.list(null, "Feature", true, null, 0, 20).content().getFirst().id());
        assertEquals("imported movie deleted", jobs.events(job.id()).getLast().reason());
        var retained = catalog.detail(catalogId);
        assertFalse(retained.title().available());
        assertEquals(metadata, retained.title().item().metadata());
        assertEquals("A private note", retained.title().item().notes());
        assertEquals("Cinema", retained.viewings().getFirst().platform());
        assertTrue(retained.downloads().getFirst().reusable());
        assertFalse(retained.downloads().getFirst().job().source().contains("tracker.test"));

        var response = api.redownload(job.id());
        assertEquals(202, response.getStatusCode().value());
        var queued = response.getBody();
        assertNotNull(queued);
        assertNotEquals(job.id(), queued.id());
        assertEquals(source, jobs.get(queued.id()).source());
        assertEquals(catalogId, catalog.ownerOf(queued.id()));
        assertFalse(queued.source().contains("tracker.test"));
        assertEquals(0, queued.selectedFileIndex());
        assertEquals(2020, queued.year());
        assertEquals(JobStatus.QUEUED, queued.status());
        assertThrows(ApiException.class, () -> api.redownload(job.id()));
    }

    @Test
    void logsAStandaloneCinemaViewingWithProvidersDisabled() throws Exception {
        try (HttpClient http = HttpClient.newHttpClient()) {
            var capabilities = http.send(request("/api/v1/catalog/capabilities").build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, capabilities.statusCode());
            assertTrue(capabilities.body().contains("\"tmdb\":false"));
            var result = http.send(request("/api/v1/catalog").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"title":"Cinema Only","mediaType":"TV","year":null}
                            """)).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(201, result.statusCode());
            var item = catalog.list("Cinema Only", MediaType.TV, 0, 10).content().getFirst().item();
            catalog.markWatched(item.id());
            catalog.markWatched(item.id());
            catalog.addViewing(item.id(), LocalDate.of(2026, 12, 4), "Streaming");
            catalog.journal(item.id(), new CatalogService.Journal(true, true, true, 0.0, "My notes"));
            assertEquals(0.0, catalog.get(item.id()).personalRating());
            catalog.journal(item.id(), new CatalogService.Journal(true, true, true, null, null));
            var details = catalog.detail(item.id());
            assertTrue(details.title().item().watched());
            assertEquals(2, details.viewings().size());
            assertTrue(details.downloads().isEmpty());
            assertNull(details.title().item().personalRating());
            assertNull(details.title().item().notes());
        }
    }

    @Test
    void deletesSharedMovieOnceAndPreservesBothSources() throws Exception {
        Job first = completeMovieFixture("4", "Duplicate Feature");
        Job second = completeMovieFixture("5", "Duplicate Feature");
        Path movie = Path.of(first.libraryPath());
        Files.createDirectory(movie.getParent());
        Files.writeString(movie, "movie");
        Files.writeString(movie.resolveSibling(".media-importer-owner"), second.id());
        String path = "/api/v1/jobs/" + first.id() + "/movie";

        try (HttpClient http = HttpClient.newHttpClient()) {
            var preview = http.send(request(path).build(), HttpResponse.BodyHandlers.ofString());
            assertEquals(200, preview.statusCode());
            assertTrue(preview.body().contains(first.id()));
            assertTrue(preview.body().contains(second.id()));
            assertEquals(409, http.send(request(path).DELETE().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
            assertTrue(Files.isRegularFile(movie));
            assertEquals(200, http.send(request(path + "?expectedJobs=2").DELETE().build(),
                    HttpResponse.BodyHandlers.discarding()).statusCode());
        }

        assertFalse(Files.exists(movie));
        assertNotNull(jobs.get(first.id()).movieDeletedAt());
        assertEquals(jobs.get(first.id()).movieDeletedAt(), jobs.get(second.id()).movieDeletedAt());
        assertEquals(first.source(), jobs.get(first.id()).source());
        assertEquals(second.source(), jobs.get(second.id()).source());
        assertEquals(2, api.list(null, "Duplicate Feature", true, null, 0, 20).totalElements());
    }

    @Test
    void deletesLegacySharedMovieWithoutAnOwnershipMarker() throws IOException {
        Job first = completeMovieFixture("6", "Legacy Shared");
        Job second = completeMovieFixture("7", "Legacy Shared");
        Path movie = Path.of(first.libraryPath());
        Files.createDirectory(movie.getParent());
        Files.writeString(movie, "movie");

        Path unrelated = Files.writeString(movie.resolveSibling("keep.txt"), "keep");
        assertEquals(409, assertThrows(ApiException.class, () -> api.deleteMovie(second.id(), 2)).status().value());
        assertEquals("keep", Files.readString(unrelated));
        assertTrue(Files.isRegularFile(movie));
        Files.delete(unrelated);

        assertNotNull(api.deleteMovie(second.id(), 2).movieDeletedAt());
        assertNotNull(jobs.get(first.id()).movieDeletedAt());
        assertFalse(Files.exists(movie.getParent()));
    }

    @Test
    void resumesAGroupDeletionFromEitherOriginalJobWithoutTouchingANewerMovie() throws IOException {
        Job first = completeMovieFixture("8", "Interrupted Shared");
        Job second = completeMovieFixture("9", "Interrupted Shared");
        Path movie = Path.of(first.libraryPath());
        Path folder = Files.createDirectory(movie.getParent());
        Files.writeString(movie, "movie");
        Path trash = Files.createDirectories(folder.getParent().resolve(".media-importer-trash"));
        Files.write(trash.resolve(second.id() + ".jobs"), List.of(first.id(), second.id()));
        Files.move(folder, trash.resolve(second.id()), StandardCopyOption.ATOMIC_MOVE);

        Job newer = completeMovieFixture("0", "Interrupted Shared");
        Files.createDirectory(folder);
        Files.writeString(movie, "newer movie");

        assertEquals(2, api.previewMovieDeletion(first.id()).jobIds().size());
        assertNotNull(api.deleteMovie(first.id(), 2).movieDeletedAt());
        assertNotNull(jobs.get(second.id()).movieDeletedAt());
        assertNull(jobs.get(newer.id()).movieDeletedAt());
        assertEquals("newer movie", Files.readString(movie));
        assertFalse(Files.exists(trash.resolve(second.id() + ".jobs")));
    }

    private Job completeMovieFixture(String hashCharacter, String title) {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + hashCharacter.repeat(40), title);
        return jobs.complete(job, job.targetPath());
    }

    @Test
    void refusesToDeleteUntrackedFilesThenRetriesAnInterruptedLegacyDeletion() throws IOException {
        Job job = prepareMovie("magnet:?xt=urn:btih:" + "b".repeat(40), "Legacy");
        Path movie = Path.of(job.targetPath());
        Path folder = Files.createDirectory(movie.getParent());
        Files.writeString(movie, "movie");
        Path extra = Files.writeString(folder.resolve("personal.txt"), "keep");
        jobs.complete(job, movie.toString());

        assertEquals(409, assertThrows(ApiException.class, () -> api.deleteMovie(job.id(), 1)).status().value());
        assertEquals("keep", Files.readString(extra));
        assertTrue(Files.exists(movie));
        Files.delete(extra);

        // Simulate interruption after the atomic move, with a new movie at the old location.
        Path trash = Files.createDirectories(folder.getParent().resolve(".media-importer-trash"));
        Files.move(folder, trash.resolve(job.id()), StandardCopyOption.ATOMIC_MOVE);
        Files.createDirectory(folder);
        Files.writeString(movie, "new movie");
        assertNotNull(api.deleteMovie(job.id(), 1).movieDeletedAt());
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

        assertEquals(409, assertThrows(ApiException.class, () -> api.deleteMovie(job.id(), 1)).status().value());
        assertEquals("movie", Files.readString(original));
        assertNull(jobs.get(job.id()).movieDeletedAt());
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path));
    }

    @Test
    void queuesAndRecoversATvPackThenAddsAnEpisodeToTheSameSeason() throws Exception {
        Job pack;
        try (HttpClient http = HttpClient.newHttpClient()) {
            var request = request("/api/v1/jobs").header("Content-Type", "application/json")
                    .POST(HttpRequest.BodyPublishers.ofString("""
                            {"source":"magnet:?xt=urn:btih:%s","mediaType":"TV"}
                            """.formatted("1".repeat(40)))).build();
            var queued = http.send(request, HttpResponse.BodyHandlers.ofString());
            assertEquals(202, queued.statusCode());
            String location = queued.headers().firstValue("location").orElseThrow();
            pack = jobs.get(location.substring(location.lastIndexOf('/') + 1));
        }
        assertEquals(MediaType.TV, pack.mediaType());
        pack = importFixture(pack, "Example.Show.S01E01.mkv", "Example.Show.S01E02.mkv",
                "Example.Show.S01E02.en.srt");
        var storedFiles = files.findByJobId(pack.id());
        importer.importEpisodes(pack, planner.plan(pack, storedFiles), storedFiles);

        importCoordinator.tick();
        assertEquals(JobStatus.COMPLETED, jobs.get(pack.id()).status());
        Path season = temp.resolve("media/shows/Example Show/Season 01");
        assertEquals("media", Files.readString(season.resolve("Example Show S01E01.mkv")));
        assertEquals("media", Files.readString(season.resolve("Example Show S01E02.en.srt")));

        Job later = importFixture(jobs.create("magnet:?xt=urn:btih:" + "2".repeat(40), null, null, MediaType.TV),
                "Example.Show.S01E03.mkv");
        importCoordinator.tick();
        assertEquals(JobStatus.COMPLETED, jobs.get(later.id()).status());
        assertTrue(Files.isRegularFile(season.resolve("Example Show S01E03.mkv")));
        assertFalse(Files.exists(temp.resolve("media/downloads/completed/Example.Show.S01E03.mkv")));
        assertEquals(0, api.list(null, "Example Show", false, null, 0, 20).totalElements());
        try (HttpClient http = HttpClient.newHttpClient()) {
            var response = http.send(request("/api/v1/jobs?status=COMPLETED&mediaType=TV&size=1").build(),
                    HttpResponse.BodyHandlers.ofString());
            assertEquals(200, response.statusCode());
            assertTrue(response.body().contains("\"totalElements\":2"));
            assertTrue(response.body().contains("\"mediaType\":\"TV\""));
        }
    }

    @Test
    void rejectsAnEpisodeCollisionBeforePublishingTheRestOfThePack() throws IOException {
        Job job = importFixture(jobs.create("magnet:?xt=urn:btih:" + "3".repeat(40), null, null, MediaType.TV),
                "Conflicting.Show.S01E01.mkv", "Conflicting.Show.S01E02.mkv");
        Path season = Files.createDirectories(temp.resolve("media/shows/Conflicting Show/Season 01"));
        Path existing = Files.writeString(season.resolve("Conflicting Show S01E02.mkv"), "keep");
        importCoordinator.tick();
        assertEquals(JobStatus.NEEDS_REVIEW, jobs.get(job.id()).status());
        assertEquals("keep", Files.readString(existing));
        assertFalse(Files.exists(season.resolve("Conflicting Show S01E01.mkv")));
    }

    private Job prepareMovie(String source, String title) {
        Job job = startImport(jobs.create(source, title, 2020));
        String name = title + " (2020).mkv";
        files.replaceAll(job.id(), List.of(new JobFileInfo(job.id(), 0, name, 5, 5, true, true)));
        Path target = temp.resolve("media/movies").resolve(title + " (2020)").resolve(name);
        return jobs.save(job.withSelection(title, 2020, 0, Instant.now())
                .withPaths(target.toString(), null, Instant.now()));
    }

    private Job importFixture(Job job, String... names) throws IOException {
        Job importing = startImport(job);
        var storedFiles = new java.util.ArrayList<JobFileInfo>();
        for (String name : names) {
            Files.writeString(temp.resolve("media/downloads/completed").resolve(name), "media");
            storedFiles.add(new JobFileInfo(job.id(), storedFiles.size(), name, 5, 5, true, name.endsWith(".mkv")));
        }
        files.replaceAll(job.id(), storedFiles);
        return importing;
    }

    private Job startImport(Job job) {
        job = jobs.transition(job, JobStatus.SUBMITTING, "test");
        job = jobs.transition(job, JobStatus.DOWNLOADING, "test");
        job = jobs.transition(job, JobStatus.VERIFYING, "test");
        job = jobs.transition(job, JobStatus.READY_TO_IMPORT, "test");
        return jobs.requestImport(job.id());
    }
}
