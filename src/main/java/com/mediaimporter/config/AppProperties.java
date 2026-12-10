package com.mediaimporter.config;

import jakarta.validation.Valid;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Positive;
import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.validation.annotation.Validated;

import java.nio.file.Path;
import java.time.Duration;

@Validated
@ConfigurationProperties(prefix = "app")
public record AppProperties(
        @NotNull Path databasePath,
        @NotNull @Valid Media media,
        @NotNull @Valid Transmission transmission,
        @NotNull @Valid Download download,
        @NotNull @Valid Imports imports,
        @NotNull @Valid Source source,
        @NotNull @Valid Scheduler scheduler,
        @NotNull @Valid Jellyfin jellyfin
) {

    public record Media(
            @NotNull Path root,
            @NotNull Path incompleteDir,
            @NotNull Path completedDir,
            @NotNull Path moviesDir
    ) {
        public Path showsDir() {
            return root.resolve("shows");
        }
    }

    public record Transmission(
            @NotBlank String rpcUrl,
            String username,
            String password,
            @NotNull Duration connectTimeout,
            @NotNull Duration readTimeout,
            boolean configureSession,
            @NotBlank String sessionDownloadDir,
            @NotBlank String sessionIncompleteDir
    ) {
    }

    public record Download(
            @NotNull Duration pollInterval,
            @NotNull Duration initialDelay,
            @Positive int maxConcurrent,
            @NotNull Duration stopTimeout,
            @NotNull Duration metadataTimeout
    ) {
    }

    public record Imports(
            boolean autoEnabled,
            @Positive int maxConcurrent,
            @Min(0) int maxRetries,
            @Min(0) long minimumFreeDiskBytes,
            @NotNull Duration pollInterval,
            @NotNull Duration initialDelay
    ) {
    }

    public record Source(
            @Positive long maxTorrentBytes,
            @NotNull Duration fetchTimeout,
            @Min(0) int maxRedirects,
            boolean allowHttp,
            boolean allowPrivateAddresses
    ) {
    }

    public record Scheduler(
            boolean enabled
    ) {
    }

    public record Jellyfin(
            boolean integrationEnabled,
            @NotBlank String baseUrl,
            @NotBlank String publicUrl,
            String apiKey,
            boolean autoScan,
            @Positive int connectTimeoutSeconds,
            @Positive int readTimeoutSeconds,
            @NotNull Duration scanDebounce,
            @NotNull Duration scanCheckInterval,
            @Positive long maxPosterBytes
    ) {
    }
}
