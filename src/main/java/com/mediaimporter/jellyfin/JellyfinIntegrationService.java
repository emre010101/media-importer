package com.mediaimporter.jellyfin;

import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import org.springframework.stereotype.Service;

import java.time.Instant;
import java.util.List;
import java.util.regex.Pattern;
@Service
public class JellyfinIntegrationService {

    private static final Pattern ITEM_ID = Pattern.compile("[0-9a-fA-F]{32}");

    private final JellyfinClient client;
    private final JellyfinScanCoordinator scans;
    private final AppProperties.Jellyfin config;

    public JellyfinIntegrationService(
            JellyfinClient client,
            JellyfinScanCoordinator scans,
            AppProperties properties
    ) {
        this.client = client;
        this.scans = scans;
        this.config = properties.jellyfin();
    }

    public Status status() {
        JellyfinScanCoordinator.ScanSnapshot scan = scans.snapshot();
        if (!config.integrationEnabled()) {
            return new Status(false, false, false, null, null, config.publicUrl(),
                    scan.state().name(), scan.lastRequestedAt(), scan.lastCompletedAt(),
                    null, "unknown");
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            return new Status(true, false, false, null, null, config.publicUrl(),
                    scan.state().name(), scan.lastRequestedAt(), scan.lastCompletedAt(),
                    "Jellyfin integration is enabled but no API key is configured", "unknown");
        }
        try {
            JellyfinSystemInfo info = client.systemInfo();
            return new Status(true, true, true, info.serverName(), info.version(),
                    config.publicUrl(), scan.state().name(), scan.lastRequestedAt(),
                    scan.lastCompletedAt(), scan.message(), "unknown");
        } catch (JellyfinException e) {
            return new Status(true, true, false, null, null, config.publicUrl(),
                    scan.state().name(), scan.lastRequestedAt(), scan.lastCompletedAt(),
                    Redactor.message(e.getMessage()), "unknown");
        }
    }

    public ScanResponse requestScan() {
        scans.requestScan();
        JellyfinScanCoordinator.ScanSnapshot scan = scans.snapshot();
        return new ScanResponse(true, scan.state().name(), scan.lastRequestedAt(),
                scan.lastCompletedAt(), scan.message());
    }

    public List<LibraryItem> library(String search, int limit) {
        requireConfigured();
        int safeLimit = Math.max(1, Math.min(limit, 60));
        return client.findMovies(search, safeLimit).stream()
                .filter(item -> item.id() != null && ITEM_ID.matcher(item.id()).matches())
                .map(item -> new LibraryItem(
                        item.id(),
                        item.name() == null ? "Untitled" : item.name(),
                        item.productionYear(),
                        "/api/v1/jellyfin/items/" + item.id().toLowerCase(java.util.Locale.ROOT)
                                + "/poster"))
                .toList();
    }

    public JellyfinImage poster(String itemId, int maxWidth) {
        requireConfigured();
        return client.primaryImage(itemId, maxWidth);
    }

    public List<LibraryItem> libraries() {
        requireConfigured();
        return client.listLibraries().stream()
                .filter(library -> library.id() != null && !library.id().isBlank())
                .map(library -> new LibraryItem(
                        library.id(),
                        library.name() == null ? "Untitled library" : library.name(),
                        null,
                        null))
                .toList();
    }

    public ItemDetails itemDetails(String itemId) {
        requireConfigured();
        JellyfinItemDetails details = client.getItem(itemId);
        return new ItemDetails(
                details.id(),
                details.name(),
                details.productionYear(),
                details.overview(),
                details.genresOrEmpty(),
                details.runtimeMinutes(),
                details.dateCreated(),
                details.officialRating(),
                details.communityRating(),
                details.indexNumber(),
                details.parentIndexNumber());
    }

    public List<SessionInfo> sessions() {
        requireConfigured();
        return client.listSessions().stream()
                .filter(session -> session.nowPlayingItemOrNull() != null)
                .map(session -> {
                    JellyfinSession.JellyfinSessionItem item = session.nowPlayingItemOrNull();
                    return new SessionInfo(
                            session.id(),
                            item.id(),
                            item.name(),
                            item.productionYear(),
                            item.type());
                })
                .toList();
    }

    private void requireConfigured() {
        if (!config.integrationEnabled()) {
            throw new JellyfinException(JellyfinException.Kind.DISABLED,
                    "Jellyfin integration is disabled");
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw new JellyfinException(JellyfinException.Kind.NOT_CONFIGURED,
                    "Jellyfin integration has no API key configured");
        }
    }

    public record Status(
            boolean integrationEnabled,
            boolean configured,
            boolean reachable,
            String serverName,
            String version,
            String publicUrl,
            String scanState,
            Instant lastScanRequestedAt,
            Instant lastScanCompletedAt,
            String message,
            /**
             * Jellyfin does not report a reliable per-item indexing result, so
             * this deliberately stays "unknown" instead of pretending a scan
             * means the movie is visible.
             */
            String indexingVerification
    ) {
    }

    public record ScanResponse(
            boolean accepted,
            String scanState,
            Instant lastScanRequestedAt,
            Instant lastScanCompletedAt,
            String message
    ) {
    }

    public record LibraryItem(
            String id,
            String name,
            Integer year,
            String posterUrl
    ) {
    }

    public record ItemDetails(
            String id,
            String name,
            Integer year,
            String overview,
            List<String> genres,
            Integer runtimeMinutes,
            String dateCreated,
            String officialRating,
            Double communityRating,
            Integer indexNumber,
            Integer parentIndexNumber
    ) {
    }

    public record SessionInfo(
            String sessionId,
            String itemId,
            String itemName,
            Integer itemYear,
            String itemType
    ) {
    }
}
