package com.mediaimporter.system;

import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.transmission.SessionInfo;
import com.mediaimporter.transmission.TransmissionClient;
import com.mediaimporter.transmission.TransmissionException;
import org.springframework.stereotype.Service;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Clock;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.Map;

@Service
public class SystemStatusService {

    private final AppProperties properties;
    private final TransmissionClient transmission;
    private final JobRepository jobs;
    private final Clock clock;

    public SystemStatusService(
            AppProperties properties,
            TransmissionClient transmission,
            JobRepository jobs,
            Clock clock
    ) {
        this.properties = properties;
        this.transmission = transmission;
        this.jobs = jobs;
        this.clock = clock;
    }

    public SystemStatus status() {
        TransmissionStatus transmissionStatus;
        try {
            SessionInfo session = transmission.sessionGet();
            transmissionStatus = new TransmissionStatus(
                    true,
                    null,
                    session.version(),
                    session.rpcVersionSemver(),
                    session.downloadDir(),
                    session.incompleteDir());
        } catch (TransmissionException e) {
            transmissionStatus = new TransmissionStatus(false, e.getMessage(), null, null, null, null);
        }

        Map<String, Integer> counts = new LinkedHashMap<>();
        int total = 0;
        for (JobStatus status : JobStatus.values()) {
            int count = jobs.countByStatus(status);
            counts.put(status.name(), count);
            total += count;
        }

        Path movies = properties.media().moviesDir().toAbsolutePath().normalize();
        Path completed = properties.media().completedDir().toAbsolutePath().normalize();
        Path incomplete = properties.media().incompleteDir().toAbsolutePath().normalize();
        long usable = -1;
        boolean sameStore = false;
        try {
            FileStore store = Files.getFileStore(movies);
            usable = store.getUsableSpace();
            sameStore = store.equals(Files.getFileStore(completed));
        } catch (IOException ignored) {
            // The startup directory check normally makes this unreachable.
        }

        String version = SystemStatusService.class.getPackage().getImplementationVersion();
        return new SystemStatus(
                clock.instant(),
                "media-importer",
                version == null ? "dev" : version,
                "v1",
                transmissionStatus.connected() ? "UP" : "DEGRADED",
                transmissionStatus,
                new StorageStatus(
                        completed.toString(),
                        incomplete.toString(),
                        movies.toString(),
                        usable,
                        sameStore),
                new JobCounts(total, counts),
                properties.imports().autoEnabled(),
                properties.download().pollInterval().toSeconds());
    }

    public record SystemStatus(
            Instant timestamp,
            String application,
            String version,
            String apiVersion,
            String status,
            TransmissionStatus transmission,
            StorageStatus storage,
            JobCounts jobs,
            boolean autoImportEnabled,
            long pollIntervalSeconds
    ) {
    }

    public record TransmissionStatus(
            boolean connected,
            String message,
            String version,
            String rpcVersion,
            String downloadDir,
            String incompleteDir
    ) {
    }

    public record StorageStatus(
            String completedDir,
            String incompleteDir,
            String moviesDir,
            long moviesUsableBytes,
            boolean sameFileStore
    ) {
    }

    public record JobCounts(int total, Map<String, Integer> byStatus) {
    }
}
