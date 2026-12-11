package com.mediaimporter.catalog;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.SourceType;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaType;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteDataSource;
import tools.jackson.databind.json.JsonMapper;

import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

class CatalogMigrationTest {
    @TempDir Path temp;

    @Test
    void migratesAV4DatabaseAndBackfillsByStoredPathWithoutMergingAmbiguousTitles() throws Exception {
        SQLiteDataSource data = new SQLiteDataSource();
        data.setUrl("jdbc:sqlite:" + temp.resolve("v4.db") + "?foreign_keys=ON");
        var flyway = Flyway.configure().dataSource(data).table("schema_history").locations("classpath:db/migration");
        flyway.target("4").load().migrate();
        JdbcClient jdbc = JdbcClient.create(data);
        JobRepository jobs = new JobRepository(jdbc);
        JobFileRepository files = new JobFileRepository(jdbc);
        Path movie = temp.resolve("movies/Archive/Archive.mkv");
        Files.createDirectories(movie.getParent());
        Files.writeString(movie, "test film");
        Job first = imported("a", movie, MediaType.MOVIE, true);
        Job second = imported("b", movie, MediaType.MOVIE, false);
        Job ambiguous = imported("c", temp.resolve("movies/Archive alternate/Archive.mkv"), MediaType.MOVIE, false);
        Job seasonOne = imported("d", temp.resolve("shows/Archive/Season 01/Archive S01E01.mkv"), MediaType.TV, false);
        Job seasonTwo = imported("e", temp.resolve("shows/Archive/Season 02/Archive S02E01.mkv"), MediaType.TV, false);
        List.of(first, second, ambiguous, seasonOne, seasonTwo).forEach(job -> assertTrue(jobs.insert(job)));

        assertEquals(1, flyway.target("5").load().migrate().migrationsExecuted);
        var props = mock(AppProperties.class);
        when(props.media()).thenReturn(new AppProperties.Media(temp, temp.resolve("incomplete"),
                temp.resolve("completed"), temp.resolve("movies")));
        var repository = new CatalogRepository(jdbc, JsonMapper.builder().build());
        var catalog = new CatalogService(repository, jobs, files, new MediaPlanner(), props, Clock.systemUTC());
        var backfill = new CatalogBackfill(jobs, catalog);
        backfill.run(null);
        String catalogId = catalog.ownerOf(first.id());
        assertNotNull(catalogId);
        backfill.run(null);
        assertEquals(catalogId, catalog.ownerOf(first.id()));
        assertEquals(catalogId, catalog.ownerOf(second.id()));
        assertNotEquals(catalogId, catalog.ownerOf(ambiguous.id()));
        assertEquals(catalog.ownerOf(seasonOne.id()), catalog.ownerOf(seasonTwo.id()));
        assertNotEquals(catalogId, catalog.ownerOf(seasonOne.id()));
        assertEquals(3, catalog.list("", null, 0, 10).totalElements());
        assertEquals(1, catalog.detail(catalogId).matches().size());
        assertEquals(2, catalog.detail(catalogId).downloads().size());
        assertTrue(catalog.detail(catalogId).title().available());
        assertEquals(first, jobs.findById(first.id()).orElseThrow());
        assertEquals(JobStatus.COMPLETED, second.status());
        assertTrue(catalog.detail(catalogId).downloads().stream().filter(entry -> entry.job().id().equals("a"))
                .findFirst().orElseThrow().reusable());
    }

    private static Job imported(String id, Path path, MediaType type, boolean deleted) {
        Instant now = Instant.parse("2026-01-01T10:00:00Z");
        String hash = id.repeat(40);
        String redacted = "magnet:?xt=urn:btih:" + hash;
        return new Job(id, redacted + "&tr=https%3A%2F%2Ftracker.test%2Fprivate",
                SourceType.MAGNET, redacted, type, "Archive", "Archive", 2020, hash, "Archive", JobStatus.COMPLETED,
                1, 0, 0, 10, 10, "/downloads", path.toString(), path.toString(), null, null, null, null,
                0, null, now, now, now, deleted ? now : null, 0);
    }
}
