package com.mediaimporter.imports;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.SourceType;
import com.mediaimporter.media.MediaPlan;
import com.mediaimporter.media.MediaType;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.time.Instant;
import java.util.Arrays;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class FileImporterTest {

    @TempDir
    Path temp;

    private Path completed;
    private Path movies;
    private FileImporter importer;

    @BeforeEach
    void setUp() throws IOException {
        Path media = temp.resolve("media");
        completed = media.resolve("downloads/completed");
        movies = media.resolve("movies");
        Files.createDirectories(completed);
        Files.createDirectories(movies);
        importer = new FileImporter(properties(media, completed, movies));
    }

    @Test
    void importsMovieAndSubtitlesThenRemovesSources() throws IOException {
        Path sourceDir = completed.resolve("Movie.2020.1080p");
        Files.createDirectories(sourceDir);
        Path video = sourceDir.resolve("movie.mkv");
        Path subtitle = sourceDir.resolve("movie.en.srt");
        Files.write(video, bytes(2048, (byte) 7));
        Files.write(subtitle, bytes(64, (byte) 3));

        List<JobFileInfo> files = List.of(
                new JobFileInfo("job", 0, "Movie.2020.1080p/movie.mkv", 2048, 2048, true, true),
                new JobFileInfo("job", 1, "Movie.2020.1080p/movie.en.srt", 64, 64, true, false));

        ImportResult result = importer.importPlan(job(), plan(), files);

        Path targetVideo = movies.resolve("Movie (2020)/Movie (2020).mkv");
        Path targetSubtitle = movies.resolve("Movie (2020)/Movie (2020).en.srt");
        assertTrue(Files.isRegularFile(targetVideo));
        assertTrue(Files.isRegularFile(targetSubtitle));
        assertEquals(2048, Files.size(targetVideo));
        assertEquals(64, Files.size(targetSubtitle));
        assertEquals(targetVideo.toString(), result.libraryPath());
        assertFalse(Files.exists(video));
        assertFalse(Files.exists(sourceDir));
    }

    @Test
    void refusesToOverwriteAnExistingLibraryDirectory() throws IOException {
        Path sourceDir = completed.resolve("Movie.2020.1080p");
        Files.createDirectories(sourceDir);
        Files.write(sourceDir.resolve("movie.mkv"), bytes(128, (byte) 1));
        Path existing = movies.resolve("Movie (2020)");
        Files.createDirectories(existing);
        Files.writeString(existing.resolve("keep.txt"), "do not touch");

        List<JobFileInfo> files = List.of(
                new JobFileInfo("job", 0, "Movie.2020.1080p/movie.mkv", 128, 128, true, true));

        assertThrows(ImportConflictException.class, () -> importer.importPlan(
                job(),
                new MediaPlan("Movie", 2020, "Movie (2020)", "Movie (2020)", "mkv", 0, List.of()),
                files));
        assertTrue(Files.exists(sourceDir.resolve("movie.mkv")));
        assertEquals("do not touch", Files.readString(existing.resolve("keep.txt")));
    }

    @Test
    void refusesMissingOrUnsafeDownloadPaths() throws IOException {
        Files.createDirectories(completed.resolve("Movie.2020.1080p"));
        assertThrows(RuntimeException.class, () -> importer.importPlan(
                job(),
                new MediaPlan("Movie", 2020, "Movie (2020)", "Movie (2020)", "mkv", 0, List.of()),
                List.of(new JobFileInfo("job", 0, "../escape.mkv", 10, 10, true, true))));
    }

    private Job job() {
        Instant now = Instant.now();
        return new Job(
                "job", "magnet:?xt=urn:btih:" + "d".repeat(40), SourceType.MAGNET,
                "magnet:?xt=urn:btih:" + "d".repeat(40), MediaType.MOVIE, null, "Movie", 2020,
                "d".repeat(40), "Movie.2020.1080p", JobStatus.IMPORTING,
                1, 0, 0, 2048 + 64, 2048 + 64,
                completed.toString(), movies.resolve("Movie (2020)/Movie (2020).mkv").toString(), null,
                null, null, null, 0, 0, null, now, now, null, null, 0);
    }

    private MediaPlan plan() {
        return new MediaPlan("Movie", 2020, "Movie (2020)", "Movie (2020)", "mkv", 0,
                List.of(new MediaPlan.SubtitleTarget(1, ".en", "srt")));
    }

    private static byte[] bytes(int size, byte value) {
        byte[] data = new byte[size];
        Arrays.fill(data, value);
        return data;
    }

    private static AppProperties properties(Path media, Path completed, Path movies) {
        Path incomplete = media.resolve("downloads/incomplete");
        return new AppProperties(
                media.resolve("db/app.db"),
                new AppProperties.Media(media, incomplete, completed, movies),
                new AppProperties.Transmission(
                        "http://127.0.0.1:9091/transmission/rpc", "", "",
                        Duration.ofSeconds(1), Duration.ofSeconds(1), false,
                        completed.toString(), incomplete.toString()),
                new AppProperties.Download(
                        Duration.ofSeconds(15), Duration.ofSeconds(5), 2, Duration.ofSeconds(30),
                        Duration.ofMinutes(15)),
                new AppProperties.Imports(
                        true, 1, 5, 0, Duration.ofSeconds(5), Duration.ofSeconds(1)),
                new AppProperties.Source(
                        10_485_760, Duration.ofSeconds(5), 3, true, false),
                new AppProperties.Scheduler(true),
                new AppProperties.Jellyfin(
                        false, "http://127.0.0.1:8096", "http://127.0.0.1:8096", "", true,
                        5, 10, Duration.ofSeconds(30), Duration.ofSeconds(5), 5_242_880));
    }
}
