package com.mediaimporter.download;

import com.mediaimporter.media.MediaType;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.SourceType;
import org.junit.jupiter.api.Test;

import java.time.Duration;
import java.time.Instant;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class DownloadCoordinatorTest {

    private static final Instant NOW = Instant.parse("2026-12-09T00:30:00Z");

    @Test
    void metadataTimeoutIsReachedAfterTheConfiguredWindow() {
        assertTrue(DownloadCoordinator.metadataTimedOut(
                jobCreatedAt(NOW.minus(Duration.ofMinutes(15))), NOW, Duration.ofMinutes(15)));
    }

    @Test
    void youngMagnetHasNotTimedOutYet() {
        assertFalse(DownloadCoordinator.metadataTimedOut(
                jobCreatedAt(NOW.minus(Duration.ofMinutes(14))), NOW, Duration.ofMinutes(15)));
    }

    @Test
    void zeroTimeoutExpiresImmediately() {
        assertTrue(DownloadCoordinator.metadataTimedOut(
                jobCreatedAt(NOW), NOW, Duration.ZERO));
    }

    private static Job jobCreatedAt(Instant createdAt) {
        String hash = "eeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeeee";
        return new Job(
                "job-1",
                "magnet:?xt=urn:btih:" + hash,
                SourceType.MAGNET,
                "magnet:?xt=urn:btih:" + hash,
                MediaType.MOVIE,
                null,
                null,
                null,
                hash,
                hash,
                JobStatus.DOWNLOADING,
                0,
                0,
                0,
                0,
                0,
                null,
                null,
                null,
                null,
                null,
                null,
                null,
                0,
                NOW,
                createdAt,
                createdAt,
                null,
                null,
                0);
    }
}
