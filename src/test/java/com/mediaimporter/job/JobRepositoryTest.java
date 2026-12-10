package com.mediaimporter.job;

import com.mediaimporter.media.MediaType;
import org.flywaydb.core.Flyway;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.dao.DataAccessException;
import org.springframework.jdbc.core.simple.JdbcClient;
import org.sqlite.SQLiteDataSource;

import java.nio.file.Path;
import java.time.Instant;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JobRepositoryTest {

    @TempDir
    Path temp;

    private JobRepository jobs;
    private JobEventRepository events;
    private JobFileRepository files;

    @BeforeEach
    void setUp() {
        SQLiteDataSource dataSource = new SQLiteDataSource();
        dataSource.setUrl("jdbc:sqlite:" + temp.resolve("test.db") + "?foreign_keys=ON");
        Flyway.configure()
                .dataSource(dataSource)
                .locations("classpath:db/migration")
                .load()
                .migrate();
        JdbcClient jdbc = JdbcClient.create(dataSource);
        jobs = new JobRepository(jdbc);
        events = new JobEventRepository(jdbc);
        files = new JobFileRepository(jdbc);
    }

    @Test
    void insertsReadsAndOptimisticallyUpdatesJobs() {
        Job job = sample();
        jobs.insert(job);

        Job loaded = jobs.findById(job.id()).orElseThrow();
        assertEquals(JobStatus.QUEUED, loaded.status());
        assertEquals(job.source(), loaded.source());
        assertEquals(0, loaded.version());

        Job downloading = job.withStatus(JobStatus.DOWNLOADING, Instant.now()).withVersion(1);
        assertTrue(jobs.update(downloading, 0));
        assertEquals(JobStatus.DOWNLOADING, jobs.findById(job.id()).orElseThrow().status());

        assertFalse(jobs.update(job, 0), "stale version must not update the row");
    }

    @Test
    void findsByStatusAndPaginates() {
        Job first = sample();
        jobs.insert(first);
        Job second = new Job(
                "second", "magnet:?xt=urn:btih:" + "b".repeat(40), SourceType.MAGNET,
                "magnet:?xt=urn:btih:" + "b".repeat(40), MediaType.MOVIE, "Second Movie", null, null,
                "b".repeat(40), "Second.Movie.2021", JobStatus.DOWNLOADING, 0, 0, 0, 0, 0,
                null, null, null, null, null, null, null, 0, null,
                Instant.now(), Instant.now(), null, null, 0);
        jobs.insert(second);

        assertEquals(1, jobs.findByStatuses(List.of(JobStatus.QUEUED), 10).size());
        assertEquals(1, jobs.findByStatuses(List.of(JobStatus.DOWNLOADING), 10).size());
        assertEquals(2, jobs.count(List.of(), null, null, null));
        assertEquals(1, jobs.count(List.of(JobStatus.DOWNLOADING), null, null, null));
        assertEquals(1, jobs.count(List.of(), "second", null, null));
        assertEquals(1, jobs.findPage(List.of(), null, null, null, 1, 0).size());
        assertEquals(1, jobs.findByTorrentHash("b".repeat(40)).stream().count());
        assertTrue(jobs.existsByTorrentHash("b".repeat(40)));
    }

    @Test
    void storesEventsAndFiles() {
        Job job = sample();
        jobs.insert(job);
        events.append(job.id(), JobStatus.QUEUED, JobStatus.SUBMITTING, "submitting to Transmission", Instant.now());

        List<JobEvent> stored = events.findByJobId(job.id());
        assertEquals(1, stored.size());
        assertEquals(JobStatus.QUEUED, stored.getFirst().fromStatus());
        assertEquals(JobStatus.SUBMITTING, stored.getFirst().toStatus());

        files.replaceAll(job.id(), List.of(
                new JobFileInfo(job.id(), 0, "Movie/movie.mkv", 1000, 500, true, true),
                new JobFileInfo(job.id(), 1, "Movie/movie.en.srt", 100, 100, true, false)));
        assertEquals(2, files.findByJobId(job.id()).size());
        assertTrue(files.findSelected(job.id(), 0).orElseThrow().video());
    }

    @Test
    void terminalJobsDoNotReserveTheirTorrentHash() {
        Job cancelled = sample().withStatus(JobStatus.CANCELLED, Instant.now());
        jobs.insert(cancelled);
        assertTrue(jobs.findActiveByTorrentHash(cancelled.torrentHash()).isEmpty());

        Job replacement = sample("job-2", cancelled.torrentHash(), JobStatus.QUEUED);
        jobs.insert(replacement);

        assertEquals("job-2",
                jobs.findActiveByTorrentHash(cancelled.torrentHash()).orElseThrow().id());
    }

    @Test
    void activeDuplicateTorrentHashIsRejected() {
        Job first = sample();
        jobs.insert(first);

        assertThrows(DataAccessException.class,
                () -> jobs.insert(sample("job-2", first.torrentHash(), JobStatus.QUEUED)));
    }

    private static Job sample() {
        return sample("job-1", "a".repeat(40), JobStatus.QUEUED);
    }

    private static Job sample(String id, String hash, JobStatus status) {
        Instant now = Instant.now();
        return new Job(
                id,
                "magnet:?xt=urn:btih:" + hash,
                SourceType.MAGNET,
                "magnet:?xt=urn:btih:" + hash,
                MediaType.MOVIE,
                "Test Movie",
                null, null,
                hash,
                "Test.Movie.2020",
                status,
                0, 0, 0, 0, 0,
                null, null, null, null, null, null, null, 0, now,
                now, now, null, null, 0);
    }
}
