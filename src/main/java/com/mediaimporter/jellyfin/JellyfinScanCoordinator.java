package com.mediaimporter.jellyfin;

import com.mediaimporter.common.Redactor;
import com.mediaimporter.config.AppProperties;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.scheduling.annotation.Scheduled;
import org.springframework.stereotype.Component;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;

/**
 * Coalesces library-refresh requests so that a burst of imports produces at
 * most one Jellyfin scan per debounce window. A scan request only tells
 * Jellyfin to look at the library; it is not proof that a movie was indexed.
 */
@Component
public class JellyfinScanCoordinator {

    private static final Logger log = LoggerFactory.getLogger(JellyfinScanCoordinator.class);

    public enum ScanState {
        DISABLED,
        IDLE,
        REQUESTED,
        SUCCEEDED,
        FAILED
    }

    private final JellyfinClient client;
    private final AppProperties.Jellyfin config;
    private final Clock clock;

    private boolean pending;
    private Instant lastRequestedAt;
    private Instant lastCompletedAt;
    private Instant lastFiredAt;
    private ScanState state = ScanState.IDLE;
    private String lastMessage;

    public JellyfinScanCoordinator(JellyfinClient client, AppProperties properties, Clock clock) {
        this.client = client;
        this.config = properties.jellyfin();
        this.clock = clock;
    }

    /**
     * Called after an import. Never throws and respects the auto-scan toggle, so
     * a missing or broken Jellyfin can never fail an import.
     */
    public boolean requestAutoScan() {
        if (!config.integrationEnabled() || !config.autoScan()) {
            return false;
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            log.debug("Skipping automatic Jellyfin scan: no API key configured");
            return false;
        }
        markPending();
        return true;
    }

    /**
     * Explicit scan request from the API. Unlike {@link #requestAutoScan()} this
     * reports missing configuration to the caller.
     */
    public void requestScan() {
        if (!config.integrationEnabled()) {
            throw new JellyfinException(JellyfinException.Kind.DISABLED,
                    "Jellyfin integration is disabled");
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            throw new JellyfinException(JellyfinException.Kind.NOT_CONFIGURED,
                    "Jellyfin integration has no API key configured");
        }
        markPending();
    }

    private synchronized void markPending() {
        pending = true;
        lastRequestedAt = clock.instant();
        state = ScanState.REQUESTED;
        lastMessage = null;
    }

    @Scheduled(fixedDelayString = "${app.jellyfin.scan-check-interval:5s}")
    public void tick() {
        if (!config.integrationEnabled()) {
            return;
        }
        Instant now = clock.instant();
        synchronized (this) {
            if (!pending) {
                return;
            }
            Duration sinceLastFire = lastFiredAt == null
                    ? Duration.ofDays(365)
                    : Duration.between(lastFiredAt, now);
            if (sinceLastFire.compareTo(config.scanDebounce()) < 0) {
                return;
            }
            pending = false;
            lastFiredAt = now;
        }

        try {
            client.refreshLibrary();
            synchronized (this) {
                lastCompletedAt = clock.instant();
                state = ScanState.SUCCEEDED;
                lastMessage = null;
            }
        } catch (JellyfinException e) {
            synchronized (this) {
                lastCompletedAt = clock.instant();
                state = ScanState.FAILED;
                lastMessage = Redactor.message(e.getMessage());
            }
            log.warn("Jellyfin library scan request failed: {}", e.getMessage());
        } catch (RuntimeException e) {
            synchronized (this) {
                lastCompletedAt = clock.instant();
                state = ScanState.FAILED;
                lastMessage = "Unexpected Jellyfin scan failure";
            }
            log.warn("Unexpected Jellyfin scan failure", e);
        }
    }

    public synchronized ScanSnapshot snapshot() {
        if (!config.integrationEnabled()) {
            return new ScanSnapshot(ScanState.DISABLED, lastRequestedAt, lastCompletedAt, null);
        }
        if (config.apiKey() == null || config.apiKey().isBlank()) {
            return new ScanSnapshot(ScanState.DISABLED, lastRequestedAt, lastCompletedAt,
                    "API key not configured");
        }
        return new ScanSnapshot(state, lastRequestedAt, lastCompletedAt, lastMessage);
    }

    public record ScanSnapshot(
            ScanState state,
            Instant lastRequestedAt,
            Instant lastCompletedAt,
            String message
    ) {
    }
}
