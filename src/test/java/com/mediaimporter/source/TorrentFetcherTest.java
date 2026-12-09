package com.mediaimporter.source;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.mediaimporter.config.AppProperties;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.get;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertArrayEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TorrentFetcherTest {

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
    void downloadsABencodedTorrent() {
        byte[] body = "d4:name4:teste".getBytes();
        server.stubFor(get(urlEqualTo("/movie.torrent"))
                .willReturn(aResponse().withStatus(200).withBody(body)));

        byte[] result = fetcher(true, true, 1024, 3)
                .fetch(URI.create(server.baseUrl() + "/movie.torrent"));

        assertArrayEquals(body, result);
    }

    @Test
    void followsValidatedRedirects() {
        byte[] body = "d4:name4:teste".getBytes();
        server.stubFor(get(urlEqualTo("/start"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "/final")));
        server.stubFor(get(urlEqualTo("/final"))
                .willReturn(aResponse().withStatus(200).withBody(body)));

        byte[] result = fetcher(true, true, 1024, 3)
                .fetch(URI.create(server.baseUrl() + "/start"));

        assertArrayEquals(body, result);
    }

    @Test
    void rejectsNonBencodedAndOversizedBodies() {
        server.stubFor(get(urlEqualTo("/not-a-torrent"))
                .willReturn(aResponse().withStatus(200).withBody("hello")));
        server.stubFor(get(urlEqualTo("/large"))
                .willReturn(aResponse().withStatus(200).withBody("d12345678901234567890e")));

        assertThrows(SourceValidationException.class,
                () -> fetcher(true, true, 1024, 3)
                        .fetch(URI.create(server.baseUrl() + "/not-a-torrent")));
        assertThrows(SourceValidationException.class,
                () -> fetcher(true, true, 10, 3)
                        .fetch(URI.create(server.baseUrl() + "/large")));
    }

    @Test
    void rejectsPrivateHostsUnlessExplicitlyAllowed() {
        SourceValidationException error = assertThrows(SourceValidationException.class,
                () -> fetcher(false, true, 1024, 3)
                        .fetch(URI.create(server.baseUrl() + "/movie.torrent")));
        assertTrue(error.getMessage().contains("private or reserved"));
    }

    @Test
    void enforcesTheRedirectLimit() {
        server.stubFor(get(urlEqualTo("/loop"))
                .willReturn(aResponse().withStatus(302).withHeader("Location", "/loop")));

        SourceValidationException error = assertThrows(SourceValidationException.class,
                () -> fetcher(true, true, 1024, 1)
                        .fetch(URI.create(server.baseUrl() + "/loop")));
        assertTrue(error.getMessage().contains("redirect limit"));
    }

    private static TorrentFetcher fetcher(
            boolean allowPrivate, boolean allowHttp, long maxBytes, int maxRedirects) {
        Path media = Path.of("build/media");
        return new TorrentFetcher(new AppProperties(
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
                        maxBytes, Duration.ofSeconds(5), maxRedirects, allowHttp, allowPrivate),
                new AppProperties.Scheduler(false),
                new AppProperties.Jellyfin(
                        false, "http://127.0.0.1:8096", "http://127.0.0.1:8096", "", true,
                        5, 10, Duration.ofSeconds(30), Duration.ofSeconds(5), 5_242_880)));
    }
}
