package com.mediaimporter.jellyfin;

import com.mediaimporter.config.AppProperties;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneId;
import java.time.ZoneOffset;
import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JellyfinScanCoordinatorTest {

    private static final String KEY = "secret-key";

    private final MutableClock clock = new MutableClock();
    private final FakeClient client = new FakeClient();

    @Test
    void doesNothingWhenTheIntegrationIsDisabled() {
        JellyfinScanCoordinator coordinator = coordinator(false, true, KEY);

        assertFalse(coordinator.requestAutoScan());
        assertEquals(JellyfinScanCoordinator.ScanState.DISABLED, coordinator.snapshot().state());
        JellyfinException error = assertThrows(JellyfinException.class, coordinator::requestScan);
        assertEquals(JellyfinException.Kind.DISABLED, error.kind());
    }

    @Test
    void doesNothingWithoutAnApiKey() {
        JellyfinScanCoordinator coordinator = coordinator(true, true, "");

        assertFalse(coordinator.requestAutoScan());
        assertEquals("API key not configured", coordinator.snapshot().message());
        JellyfinException error = assertThrows(JellyfinException.class, coordinator::requestScan);
        assertEquals(JellyfinException.Kind.NOT_CONFIGURED, error.kind());
    }

    @Test
    void honoursTheAutoScanToggle() {
        JellyfinScanCoordinator coordinator = coordinator(true, false, KEY);

        assertFalse(coordinator.requestAutoScan());
        coordinator.tick();

        assertEquals(0, client.refreshes);
    }

    @Test
    void coalescesRequestsIntoOneRefreshPerDebounceWindow() {
        JellyfinScanCoordinator coordinator = coordinator(true, true, KEY);

        assertTrue(coordinator.requestAutoScan());
        coordinator.tick();
        assertEquals(1, client.refreshes);
        assertEquals(JellyfinScanCoordinator.ScanState.SUCCEEDED, coordinator.snapshot().state());

        assertTrue(coordinator.requestAutoScan());
        clock.advance(Duration.ofSeconds(10));
        coordinator.tick();
        assertEquals(1, client.refreshes);

        clock.advance(Duration.ofSeconds(25));
        coordinator.tick();
        assertEquals(2, client.refreshes);
    }

    @Test
    void recordsAFailedRefreshAndCanRetryLater() {
        client.failure = new JellyfinException(JellyfinException.Kind.UNAVAILABLE, "Jellyfin is down");
        JellyfinScanCoordinator coordinator = coordinator(true, true, KEY);

        coordinator.requestScan();
        coordinator.tick();

        assertEquals(JellyfinScanCoordinator.ScanState.FAILED, coordinator.snapshot().state());
        assertEquals("Jellyfin is down", coordinator.snapshot().message());
        assertEquals(0, client.refreshes);

        client.failure = null;
        clock.advance(Duration.ofSeconds(31));
        coordinator.requestScan();
        coordinator.tick();

        assertEquals(JellyfinScanCoordinator.ScanState.SUCCEEDED, coordinator.snapshot().state());
        assertNull(coordinator.snapshot().message());
        assertEquals(1, client.refreshes);
    }

    private JellyfinScanCoordinator coordinator(boolean enabled, boolean autoScan, String apiKey) {
        return new JellyfinScanCoordinator(client,
                properties(enabled, autoScan, apiKey), clock);
    }

    static AppProperties properties(boolean enabled, boolean autoScan, String apiKey) {
        Path media = Path.of("build/media");
        return new AppProperties(
                Path.of("build/test.db"),
                new AppProperties.Media(media,
                        media.resolve("downloads/incomplete"),
                        media.resolve("downloads/completed"),
                        media.resolve("movies")),
                new AppProperties.Transmission(
                        "http://127.0.0.1:9091/transmission/rpc", "", "",
                        Duration.ofSeconds(2), Duration.ofSeconds(5), false,
                        "/completed", "/incomplete"),
                new AppProperties.Download(
                        Duration.ofSeconds(15), Duration.ofSeconds(5), 2, Duration.ofSeconds(30),
                        Duration.ofMinutes(15)),
                new AppProperties.Imports(
                        true, 1, 5, 0, Duration.ofSeconds(5), Duration.ofSeconds(2)),
                new AppProperties.Source(
                        10_485_760, Duration.ofSeconds(5), 3, true, false),
                new AppProperties.Scheduler(false),
                new AppProperties.Jellyfin(
                        enabled, "http://jellyfin:8096", "http://localhost:8096", apiKey, autoScan,
                        2, 5, Duration.ofSeconds(30), Duration.ofSeconds(5), 5_242_880));
    }

    static final class MutableClock extends Clock {

        private Instant now = Instant.parse("2026-01-01T00:00:00Z");

        void advance(Duration duration) {
            now = now.plus(duration);
        }

        @Override
        public ZoneId getZone() {
            return ZoneOffset.UTC;
        }

        @Override
        public Clock withZone(ZoneId zone) {
            return this;
        }

        @Override
        public Instant instant() {
            return now;
        }
    }

    static final class FakeClient implements JellyfinClient {

        int refreshes;
        RuntimeException failure;
        List<JellyfinItem> items = List.of();
        JellyfinImage image = new JellyfinImage(new byte[]{1}, "image/jpeg");

        @Override
        public JellyfinSystemInfo systemInfo() {
            if (failure != null) {
                throw failure;
            }
            return new JellyfinSystemInfo("server-id", "Home Jellyfin", "10.11.6", "Linux");
        }

        @Override
        public void refreshLibrary() {
            if (failure != null) {
                throw failure;
            }
            refreshes++;
        }

        @Override
        public List<JellyfinItem> findMovies(String searchTerm, int limit) {
            if (failure != null) {
                throw failure;
            }
            return items;
        }

        @Override
        public JellyfinImage primaryImage(String itemId, int maxWidth) {
            if (failure != null) {
                throw failure;
            }
            return image;
        }

        @Override
        public List<JellyfinLibrary> listLibraries() {
            return List.of();
        }

        @Override
        public JellyfinItemDetails getItem(String itemId) {
            return new JellyfinItemDetails(itemId, "Test Item", 2024, null, List.of(), null, null, null, null, null, null);
        }

        @Override
        public List<JellyfinSession> listSessions() {
            return List.of();
        }
    }
}
