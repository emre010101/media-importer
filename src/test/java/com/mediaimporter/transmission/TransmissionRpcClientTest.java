package com.mediaimporter.transmission;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.github.tomakehurst.wiremock.stubbing.Scenario;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.source.TorrentPayload;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.aResponse;
import static com.github.tomakehurst.wiremock.client.WireMock.containing;
import static com.github.tomakehurst.wiremock.client.WireMock.equalTo;
import static com.github.tomakehurst.wiremock.client.WireMock.okJson;
import static com.github.tomakehurst.wiremock.client.WireMock.post;
import static com.github.tomakehurst.wiremock.client.WireMock.postRequestedFor;
import static com.github.tomakehurst.wiremock.client.WireMock.urlEqualTo;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TransmissionRpcClientTest {

    private static final String PATH = "/transmission/rpc";
    private static final String HASH = "ABCDEF0123456789ABCDEF0123456789ABCDEF01";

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
    void negotiatesTheSessionIdAfterHttp409() {
        server.stubFor(post(urlEqualTo(PATH))
                .inScenario("csrf")
                .whenScenarioStateIs(Scenario.STARTED)
                .withBasicAuth("user", "pass")
                .willSetStateTo("ready")
                .willReturn(aResponse()
                        .withStatus(409)
                        .withHeader("X-Transmission-Session-Id", "session-1")));

        server.stubFor(post(urlEqualTo(PATH))
                .inScenario("csrf")
                .whenScenarioStateIs("ready")
                .withBasicAuth("user", "pass")
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":1,"result":{
                          "version":"4.1.4",
                          "rpc_version_semver":"6.0.0",
                          "download_dir":"/media/downloads/completed",
                          "incomplete_dir":"/media/downloads/incomplete",
                          "incomplete_dir_enabled":true
                        }}
                        """)));

        TransmissionRpcClient client = client("user", "pass");
        SessionInfo session = client.sessionGet();

        assertEquals("4.1.4", session.version());
        assertEquals("/media/downloads/completed", session.downloadDir());
        server.verify(2, postRequestedFor(urlEqualTo(PATH)));
        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withHeader("X-Transmission-Session-Id", equalTo("session-1")));
    }

    @Test
    void addsMagnetsWithSnakeCaseParametersAndLabels() {
        server.stubFor(post(urlEqualTo(PATH))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":2,"result":{
                          "torrent_added":{"id":7,"hash_string":"%s","name":"The.Matrix.1999.1080p"}
                        }}
                        """.formatted(HASH))));

        TransmissionRpcClient client = client("user", "pass");
        TorrentAddResult result = client.add(
                TorrentPayload.magnet("magnet:?xt=urn:btih:" + HASH, HASH.toLowerCase()),
                "/media/downloads/completed");

        assertFalse(result.isDuplicate());
        assertEquals(HASH.toLowerCase(), result.torrent().normalisedHash());
        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_add\""))
                .withRequestBody(containing("\"download_dir\":\"/media/downloads/completed\""))
                .withRequestBody(containing("\"labels\":[\"media-importer\"]"))
                .withRequestBody(containing("\"filename\":\"magnet:?xt=urn:btih:" + HASH + "\"")));
    }

    @Test
    void addsFetchedMetainfoAsBase64() {
        server.stubFor(post(urlEqualTo(PATH))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":3,"result":{
                          "torrent_duplicate":{"id":7,"hash_string":"%s","name":"Existing.Movie.2020"}
                        }}
                        """.formatted(HASH))));

        TransmissionRpcClient client = client("user", "pass");
        TorrentAddResult result = client.add(TorrentPayload.metainfo("ZGF0YQ=="), "/completed");

        assertTrue(result.isDuplicate());
        assertEquals("Existing.Movie.2020", result.torrent().name());
        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(containing("\"metainfo\":\"ZGF0YQ==\"")));
    }

    @Test
    void parsesTorrentFilesAndWantedFlags() {
        server.stubFor(post(urlEqualTo(PATH))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":4,"result":{"torrents":[{
                          "id":7,
                          "hash_string":"%s",
                          "name":"Movie.2020.1080p",
                          "status":6,
                          "percent_done":1.0,
                          "is_finished":true,
                          "rate_download":0,
                          "eta":-1,
                          "total_size":1000,
                          "left_until_done":0,
                          "download_dir":"/media/downloads/completed",
                          "error":0,
                          "error_string":"",
                          "metadata_percent_complete":1.0,
                          "files":[
                            {"name":"Movie.2020.1080p/movie.mkv","length":900,"bytes_completed":900},
                            {"name":"Movie.2020.1080p/movie.en.srt","length":100,"bytes_completed":100}
                          ],
                          "file_stats":[{"wanted":true,"priority":0},{"wanted":true,"priority":0}],
                          "wanted":[true,true]
                        }]}}
                        """.formatted(HASH))));

        TransmissionRpcClient client = client("user", "pass");
        List<TorrentInfo> torrents = client.getTorrents(List.of(HASH));

        assertEquals(1, torrents.size());
        TorrentInfo torrent = torrents.getFirst();
        assertTrue(torrent.complete());
        assertEquals(2, torrent.files().size());
        assertEquals(List.of(0, 1), torrent.wantedIndices());
        assertEquals("movie.en.srt", torrent.files().get(1).name().substring(
                torrent.files().get(1).name().lastIndexOf('/') + 1));
        server.verify(postRequestedFor(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_get\""))
                .withRequestBody(containing("\"ids\":[\"" + HASH + "\"]")));
    }

    @Test
    void mapsJsonRpcErrors() {
        server.stubFor(post(urlEqualTo(PATH))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":5,"error":{"code":-32000,"message":"invalid torrent"}}
                        """)));

        TransmissionException exception = assertThrows(TransmissionException.class,
                () -> client("user", "pass").sessionGet());
        assertEquals(TransmissionException.Kind.RPC_ERROR, exception.kind());
        assertTrue(exception.getMessage().contains("invalid torrent"));
    }

    @Test
    void mapsAuthenticationFailures() {
        server.stubFor(post(urlEqualTo(PATH))
                .willReturn(aResponse().withStatus(401)));

        TransmissionException exception = assertThrows(TransmissionException.class,
                () -> client("user", "wrong").sessionGet());
        assertEquals(TransmissionException.Kind.AUTHENTICATION, exception.kind());
    }

    @Test
    void confirmsThatATorrentStopped() {
        server.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_stop\""))
                .willReturn(okJson("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}")));
        server.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_get\""))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":2,"result":{"torrents":[{
                          "id":7,"hash_string":"%s","name":"Movie","status":0,
                          "percent_done":1.0,"is_finished":true,"rate_download":0,"eta":0,
                          "total_size":1,"left_until_done":0,"download_dir":"/completed",
                          "error":0,"error_string":"","metadata_percent_complete":1.0,
                          "files":[],"file_stats":[],"wanted":[]
                        }]}}
                        """.formatted(HASH))));

        assertTrue(client("user", "pass").ensureStopped(HASH, Duration.ofSeconds(1)));
    }

    @Test
    void reportsWhenATorrentDoesNotStopInTime() {
        server.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_stop\""))
                .willReturn(okJson("{\"jsonrpc\":\"2.0\",\"id\":1,\"result\":{}}")));
        server.stubFor(post(urlEqualTo(PATH))
                .withRequestBody(containing("\"method\":\"torrent_get\""))
                .willReturn(okJson("""
                        {"jsonrpc":"2.0","id":2,"result":{"torrents":[{
                          "id":7,"hash_string":"%s","name":"Movie","status":4,
                          "percent_done":0.5,"is_finished":false,"rate_download":0,"eta":0,
                          "total_size":200,"left_until_done":100,"download_dir":"/completed",
                          "error":0,"error_string":"","metadata_percent_complete":1.0,
                          "files":[],"file_stats":[],"wanted":[]
                        }]}}
                        """.formatted(HASH))));

        assertFalse(client("user", "pass").ensureStopped(HASH, Duration.ZERO));
    }

    private TransmissionRpcClient client(String user, String password) {
        return new TransmissionRpcClient(properties(server.baseUrl() + PATH, user, password));
    }

    static AppProperties properties(String url, String user, String password) {
        return new AppProperties(
                Path.of("build/test.db"),
                new AppProperties.Media(
                        Path.of("build/media"),
                        Path.of("build/media/downloads/incomplete"),
                        Path.of("build/media/downloads/completed"),
                        Path.of("build/media/movies")),
                new AppProperties.Transmission(
                        url, user, password,
                        Duration.ofSeconds(2), Duration.ofSeconds(5), false,
                        "/media/downloads/completed", "/media/downloads/incomplete"),
                new AppProperties.Download(
                        Duration.ofSeconds(15), Duration.ofSeconds(5), 2, Duration.ofSeconds(30),
                        Duration.ofMinutes(15)),
                new AppProperties.Imports(
                        true, 1, 5, 0, Duration.ofSeconds(5), Duration.ofSeconds(2)),
                new AppProperties.Source(
                        10_485_760, Duration.ofSeconds(10), 3, true, false),
                new AppProperties.Scheduler(true),
                new AppProperties.Jellyfin(
                        false, "http://127.0.0.1:8096", "http://127.0.0.1:8096", "", true,
                        5, 10, Duration.ofSeconds(30), Duration.ofSeconds(5), 5_242_880));
    }
}
