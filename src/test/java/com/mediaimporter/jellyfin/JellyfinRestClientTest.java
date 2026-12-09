package com.mediaimporter.jellyfin;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.mediaimporter.config.AppProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.getRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.client.WireMock.urlPathEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class JellyfinRestClientTest {

    private static final String ITEM_ID = "0123456789abcdef0123456789abcdef";
    private static final String KEY = "super-secret-key";

    private WireMockServer server;

    @BeforeEach
    void startServer() {
        server = new WireMockServer(options().dynamicPort());
        server.start();
    }

    @AfterEach
    void stopServer() {
        if (server != null) {
            server.stop();
        }
    }

    @Test
    void readsSystemInfoWithTheApiKeyHeader() {
        server.stubFor(get(urlEqualTo("/System/Info"))
                .withHeader("X-Emby-Token", equalTo(KEY))
                .willReturn(okJson("""
                        {"Id":"server-id","ServerName":"Home Jellyfin","Version":"10.11.6"}
                        """)));

        JellyfinSystemInfo info = client(true, KEY, 5_242_880).systemInfo();

        assertEquals("Home Jellyfin", info.serverName());
        assertEquals("10.11.6", info.version());
    }

    @Test
    void requestsALibraryRefresh() {
        server.stubFor(post(urlEqualTo("/Library/Refresh"))
                .withHeader("X-Emby-Token", equalTo(KEY))
                .willReturn(aResponse().withStatus(204)));

        client(true, KEY, 5_242_880).refreshLibrary();

        server.verify(postRequestedFor(urlEqualTo("/Library/Refresh")));
    }

    @Test
    void searchesMoviesAndSendsTheSearchTerm() {
        server.stubFor(get(urlPathEqualTo("/Items"))
                .withQueryParam("Recursive", equalTo("true"))
                .withQueryParam("IncludeItemTypes", equalTo("Movie"))
                .withQueryParam("SearchTerm", equalTo("matrix"))
                .willReturn(okJson("""
                        {"Items":[{"Id":"%s","Name":"The Matrix","ProductionYear":1999,
                        "Path":"/media/movies/The Matrix (1999)/The Matrix (1999).mkv"}],
                        "TotalRecordCount":1}
                        """.formatted(ITEM_ID))));

        List<JellyfinItem> items = client(true, KEY, 5_242_880).findMovies("matrix", 10);

        assertEquals(1, items.size());
        assertEquals("The Matrix", items.get(0).name());
        assertEquals(1999, items.get(0).productionYear());
        server.verify(getRequestedFor(urlPathEqualTo("/Items")));
    }

    @Test
    void proxiesAPosterImageWithASizeCap() {
        server.stubFor(get(urlPathEqualTo("/Items/" + ITEM_ID + "/Images/Primary"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "image/png")
                        .withBody(new byte[]{1, 2, 3})));

        JellyfinImage image = client(true, KEY, 5_242_880).primaryImage(ITEM_ID, 300);

        assertEquals("image/png", image.contentType());
        assertEquals(3, image.content().length);
        server.verify(getRequestedFor(urlPathEqualTo("/Items/" + ITEM_ID + "/Images/Primary"))
                .withQueryParam("maxWidth", equalTo("300")));
    }

    @Test
    void downgradesAnUnsafeImageContentTypeToJpeg() {
        server.stubFor(get(urlPathEqualTo("/Items/" + ITEM_ID + "/Images/Primary"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "image/svg+xml")
                        .withBody(new byte[]{1, 2, 3})));

        JellyfinImage image = client(true, KEY, 5_242_880).primaryImage(ITEM_ID, 300);

        assertEquals("image/jpeg", image.contentType());
    }

    @Test
    void rejectsAnOversizedPoster() {
        server.stubFor(get(urlPathEqualTo("/Items/" + ITEM_ID + "/Images/Primary"))
                .willReturn(aResponse()
                        .withStatus(200)
                        .withHeader("Content-Type", "image/png")
                        .withBody(new byte[]{1, 2, 3, 4, 5, 6, 7, 8})));

        JellyfinException error = assertThrows(JellyfinException.class,
                () -> client(true, KEY, 4).primaryImage(ITEM_ID, 300));

        assertEquals(JellyfinException.Kind.INVALID_RESPONSE, error.kind());
    }

    @Test
    void rejectsAnInvalidItemIdWithoutCallingJellyfin() {
        JellyfinException error = assertThrows(JellyfinException.class,
                () -> client(true, KEY, 5_242_880).primaryImage("../../System/Info", 300));

        assertEquals(JellyfinException.Kind.NOT_FOUND, error.kind());
        server.verify(0, getRequestedFor(urlPathEqualTo("/Items")));
    }

    @Test
    void reportsUnauthorizedWithoutLeakingTheKey() {
        server.stubFor(get(urlEqualTo("/System/Info"))
                .willReturn(aResponse().withStatus(401)));

        JellyfinException error = assertThrows(JellyfinException.class,
                () -> client(true, KEY, 5_242_880).systemInfo());

        assertEquals(JellyfinException.Kind.UNAUTHORIZED, error.kind());
        assertFalse(error.getMessage().contains(KEY));
    }

    @Test
    void doesNotCallJellyfinWhenDisabled() {
        JellyfinException error = assertThrows(JellyfinException.class,
                () -> client(false, KEY, 5_242_880).systemInfo());

        assertEquals(JellyfinException.Kind.DISABLED, error.kind());
        server.verify(0, getRequestedFor(urlEqualTo("/System/Info")));
    }

    @Test
    void doesNotCallJellyfinWithoutAnApiKey() {
        JellyfinException error = assertThrows(JellyfinException.class,
                () -> client(true, "", 5_242_880).systemInfo());

        assertEquals(JellyfinException.Kind.NOT_CONFIGURED, error.kind());
        server.verify(0, getRequestedFor(urlEqualTo("/System/Info")));
    }

    @Test
    void normalisesABaseUrlWithATrailingSlash() {
        server.stubFor(get(urlEqualTo("/System/Info"))
                .willReturn(okJson("""
                        {"ServerName":"Slash","Version":"1"}
                        """)));

        JellyfinRestClient client = new JellyfinRestClient(
                properties(server.baseUrl() + "/", true, KEY, 5_242_880));

        assertTrue(client.systemInfo().serverName().equals("Slash"));
    }

    private JellyfinRestClient client(boolean enabled, String apiKey, long maxPosterBytes) {
        return new JellyfinRestClient(properties(server.baseUrl(), enabled, apiKey, maxPosterBytes));
    }

    static AppProperties properties(String baseUrl, boolean enabled, String apiKey, long maxPosterBytes) {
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
                        enabled, baseUrl, "http://127.0.0.1:8096", apiKey, true,
                        5, 20, Duration.ofSeconds(30), Duration.ofSeconds(5), maxPosterBytes));
    }
}
