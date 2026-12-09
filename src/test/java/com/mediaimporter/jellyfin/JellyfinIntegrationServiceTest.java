package com.mediaimporter.jellyfin;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JellyfinIntegrationServiceTest {

    private static final String ID = "ABCDEF0123456789ABCDEF0123456789";

    @Test
    void reportsADisabledIntegrationWithoutCallingJellyfin() {
        FakeClient client = new FakeClient();
        JellyfinIntegrationService service = service(client, false, true, "key");
        client.failure = new IllegalStateException("must not call Jellyfin");

        JellyfinIntegrationService.Status status = service.status();

        assertFalse(status.integrationEnabled());
        assertFalse(status.configured());
        assertFalse(status.reachable());
        assertEquals("DISABLED", status.scanState());
        assertEquals("unknown", status.indexingVerification());
    }

    @Test
    void reportsAnEnabledIntegrationWithoutAKey() {
        JellyfinIntegrationService service = service(new FakeClient(), true, true, "");

        JellyfinIntegrationService.Status status = service.status();

        assertTrue(status.integrationEnabled());
        assertFalse(status.configured());
        assertFalse(status.reachable());
        assertTrue(status.message().contains("API key"));

        JellyfinException error = assertThrows(JellyfinException.class,
                () -> service.library(null, 10));
        assertEquals(JellyfinException.Kind.NOT_CONFIGURED, error.kind());
    }

    @Test
    void mapsLibraryItemsToSafePosterUrls() {
        FakeClient client = new FakeClient();
        client.items = List.of(
                new JellyfinItem(ID, "The Matrix", 1999),
                new JellyfinItem("../../etc/passwd", "Bad item", 2000));
        JellyfinIntegrationService service = service(client, true, true, "key");

        JellyfinIntegrationService.Status status = service.status();
        assertTrue(status.reachable());
        assertEquals("Home Jellyfin", status.serverName());
        assertEquals("unknown", status.indexingVerification());

        List<JellyfinIntegrationService.LibraryItem> items = service.library("matrix", 10);
        assertEquals(1, items.size());
        assertEquals("The Matrix", items.get(0).name());
        assertEquals("/api/v1/jellyfin/items/"
                + ID.toLowerCase(java.util.Locale.ROOT) + "/poster", items.get(0).posterUrl());
    }

    @Test
    void clampsTheRequestedLimitBeforeCallingJellyfin() {
        FakeClient client = new FakeClient();
        JellyfinIntegrationService service = service(client, true, true, "key");

        service.library(null, 500);

        assertEquals(60, client.lastLimit);
    }

    @Test
    void requestsAScanAndReportsTheQueuedState() {
        JellyfinIntegrationService service = service(new FakeClient(), true, true, "key");

        JellyfinIntegrationService.ScanResponse response = service.requestScan();

        assertTrue(response.accepted());
        assertEquals("REQUESTED", response.scanState());
    }

    @Test
    void reportsUnreachableJellyfinAsDegradedNotAnError() {
        FakeClient client = new FakeClient();
        client.failure = new JellyfinException(JellyfinException.Kind.UNAVAILABLE, "down");
        JellyfinIntegrationService service = service(client, true, true, "key");

        JellyfinIntegrationService.Status status = service.status();

        assertTrue(status.integrationEnabled());
        assertTrue(status.configured());
        assertFalse(status.reachable());
        assertEquals("down", status.message());
    }

    private JellyfinIntegrationService service(
            FakeClient client, boolean enabled, boolean autoScan, String key) {
        JellyfinScanCoordinator coordinator = new JellyfinScanCoordinator(client,
                JellyfinScanCoordinatorTest.properties(enabled, autoScan, key),
                new JellyfinScanCoordinatorTest.MutableClock());
        return new JellyfinIntegrationService(client, coordinator,
                JellyfinScanCoordinatorTest.properties(enabled, autoScan, key));
    }

    private static final class FakeClient implements JellyfinClient {

        RuntimeException failure;
        List<JellyfinItem> items = List.of();
        int lastLimit;

        @Override
        public JellyfinSystemInfo systemInfo() {
            if (failure != null) {
                throw failure;
            }
            return new JellyfinSystemInfo("id", "Home Jellyfin", "10.11.6", "Linux");
        }

        @Override
        public void refreshLibrary() {
            if (failure != null) {
                throw failure;
            }
        }

        @Override
        public List<JellyfinItem> findMovies(String searchTerm, int limit) {
            if (failure != null) {
                throw failure;
            }
            lastLimit = limit;
            return items;
        }

        @Override
        public JellyfinImage primaryImage(String itemId, int maxWidth) {
            if (failure != null) {
                throw failure;
            }
            return new JellyfinImage(new byte[]{1}, "image/jpeg");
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
