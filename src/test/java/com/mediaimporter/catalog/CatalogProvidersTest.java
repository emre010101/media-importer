package com.mediaimporter.catalog;

import com.github.tomakehurst.wiremock.WireMockServer;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.download.DownloadCoordinator;
import com.mediaimporter.job.JobService;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.job.SourceType;
import com.mediaimporter.media.MediaType;
import com.mediaimporter.source.TorrentPayload;
import com.mediaimporter.transmission.AddedTorrent;
import com.mediaimporter.transmission.TorrentAddResult;
import com.mediaimporter.transmission.TorrentInfo;
import com.mediaimporter.transmission.TransmissionClient;
import org.junit.jupiter.api.AfterAll;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.io.TempDir;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;

import java.nio.file.Path;
import java.util.List;

import static com.github.tomakehurst.wiremock.client.WireMock.*;
import static com.github.tomakehurst.wiremock.core.WireMockConfiguration.options;
import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.ArgumentMatchers.*;
import static org.mockito.Mockito.verify;
import static org.mockito.Mockito.when;

@SpringBootTest(properties = {"app.scheduler.enabled=false", "app.transmission.configure-session=false",
        "spring.main.banner-mode=off", "PROWLARR_INDEXER_IDS=3"})
class CatalogProvidersTest {
    private static final String HASH = "a".repeat(40);
    private static final String KEY = "mock-prowlarr-key";
    private static final WireMockServer provider = new WireMockServer(options().dynamicPort());
    @TempDir static Path temp;

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        provider.start();
        Path media = temp.resolve("media");
        registry.add("app.database-path", () -> temp.resolve("providers.db").toString());
        registry.add("app.media.root", media::toString);
        registry.add("app.media.incomplete-dir", () -> media.resolve("downloads/incomplete").toString());
        registry.add("app.media.completed-dir", () -> media.resolve("downloads/completed").toString());
        registry.add("app.media.movies-dir", () -> media.resolve("movies").toString());
        registry.add("app.catalog.tmdb-base", () -> provider.baseUrl() + "/tmdb");
        registry.add("app.catalog.omdb-base", () -> provider.baseUrl() + "/omdb");
        registry.add("TMDB_READ_TOKEN", () -> "mock-tmdb-token");
        registry.add("OMDB_API_KEY", () -> "mock-omdb-key");
        registry.add("PROWLARR_BASE_URL", provider::baseUrl);
        registry.add("PROWLARR_API_KEY", () -> KEY);
    }

    @AfterAll static void stop() { provider.stop(); }
    @BeforeEach void reset() { provider.resetAll(); }

    @Autowired MetadataProviders metadata;
    @Autowired CatalogService catalog;
    @Autowired TorrentSearch torrents;
    @Autowired JobService jobs;
    @Autowired DownloadCoordinator coordinator;
    @MockitoBean TransmissionClient transmission;

    @Test
    void filtersOnVerifiedImdbRatingsAndKeepsTmdbScoresSeparate() {
        provider.stubFor(get(urlPathEqualTo("/tmdb/discover/movie")).withHeader("Authorization", equalTo("Bearer mock-tmdb-token"))
                .withQueryParam("primary_release_date.gte", equalTo("2020-01-01"))
                .willReturn(okJson("""
                        {"total_pages":2,"results":[
                          {"id":423,"title":"IMDb match","release_date":"2022-01-01","vote_count":100,"vote_average":6.2},
                          {"id":424,"title":"TMDB only","release_date":"2022-01-01","vote_count":100,"vote_average":9.2},
                          {"id":425,"title":"Mismatched ID","release_date":"2022-01-01","vote_count":100,"vote_average":9.5}
                        ]}
                        """)));
        externalId(423, "tt1111423");
        externalId(424, "tt1111424");
        externalId(425, "tt1111425");
        omdb("tt1111423", "tt1111423", 8.4);
        omdb("tt1111424", "tt1111424", 5.4);
        omdb("tt1111425", "tt9999999", 9.9);

        var result = metadata.search(filters(MetadataProviders.RatingSource.IMDB, false));
        assertEquals(1, result.results().size());
        assertEquals(2, result.imdbRated());
        assertTrue(result.hasMore());
        var match = result.results().getFirst();
        assertEquals(6.2, match.tmdbRating().value());
        assertEquals(8.4, match.imdbRating().value());
        assertEquals(2100L, match.imdbRating().votes());
        assertEquals("IMDb (via OMDb)", match.imdbRating().source());
        var tmdb = metadata.search(filters(MetadataProviders.RatingSource.TMDB, false));
        assertEquals(List.of(424, 425), tmdb.results().stream().map(CatalogMetadata::tmdbId).toList());
        assertNull(tmdb.results().getFirst().imdbRating());
    }

    @Test
    void handlesProviderQuotaAndUnavailableIndexerWithoutReturningSecrets() {
        provider.stubFor(get(urlPathEqualTo("/tmdb/discover/movie")).willReturn(okJson("""
                {"total_pages":1,"results":[
                  {"id":428,"title":"First","release_date":"2022-01-01"},
                  {"id":429,"title":"Second","release_date":"2022-01-01"}
                ]}
                """)));
        externalId(428, "tt1111428");
        provider.stubFor(get(urlPathEqualTo("/omdb/")).willReturn(okJson("""
                {"Response":"False","Error":"Request limit reached"}
                """)));
        var result = metadata.search(filters(MetadataProviders.RatingSource.IMDB, false));
        assertTrue(result.results().isEmpty());
        assertEquals(2, result.imdbUnavailable());
        provider.verify(0, getRequestedFor(urlPathEqualTo("/tmdb/movie/429/external_ids")));

        provider.resetAll();
        provider.stubFor(get(urlPathEqualTo("/tmdb/discover/movie")).willReturn(aResponse().withStatus(429)));
        assertEquals("PROVIDER_QUOTA", assertThrows(ApiException.class,
                () -> metadata.search(filters(MetadataProviders.RatingSource.TMDB, false))).code());
        indexers();
        provider.stubFor(get(urlPathEqualTo("/api/v1/search")).willReturn(aResponse().withStatus(500).withBody(KEY)));
        var item = catalog.addManual("Unavailable", MediaType.MOVIE, null);
        var failure = assertThrows(ApiException.class, () -> torrents.forCatalog(item.id()));
        assertEquals("INDEXER_UNAVAILABLE", failure.code());
        assertFalse(failure.getMessage().contains(KEY));

        provider.resetAll();
        indexers();
        provider.stubFor(get(urlPathEqualTo("/api/v1/search")).willReturn(okJson("[]")));
        provider.stubFor(get(urlPathEqualTo("/api/v1/indexerstatus")).willReturn(okJson("[]")));
        assertTrue(torrents.forCatalog(item.id()).isEmpty());
    }

    @Test
    void retriesAnEmptyQualifiedSearchWithTheYearAsAKeyword() {
        indexers();
        metadataDetail("movie", "title", 603);
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withQueryParam("query", equalTo("Mock Title {year:2022} {imdbid:tt1234603} {tmdbid:603}"))
                .withQueryParam("type", equalTo("movie"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("indexerIds", equalTo("3"))
                .willReturn(okJson("[]")));
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withQueryParam("query", equalTo("Mock Title 2022"))
                .withQueryParam("type", equalTo("movie"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("indexerIds", equalTo("3"))
                .willReturn(okJson("""
                        [{"title":"Mock.Title.2022.1080p","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:%s"}]
                        """.formatted("f".repeat(40)))));
        var releases = torrents.forDiscovery(MediaType.MOVIE, 603);
        assertEquals(1, releases.size());
        assertNotNull(releases.getFirst().selectionId());
        provider.verify(2, getRequestedFor(urlPathEqualTo("/api/v1/search")));
        provider.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/indexerstatus")));
    }

    @Test
    void retriesWithThePlainTitleWhenBothYearSearchesAreEmpty() {
        indexers();
        metadataDetail("movie", "title", 602);
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withQueryParam("query", equalTo("Mock Title {year:2022} {imdbid:tt1234602} {tmdbid:602}"))
                .withQueryParam("type", equalTo("movie"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("indexerIds", equalTo("3"))
                .willReturn(okJson("[]")));
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withQueryParam("query", equalTo("Mock Title 2022"))
                .withQueryParam("type", equalTo("movie"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("indexerIds", equalTo("3"))
                .willReturn(okJson("[]")));
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withQueryParam("query", equalTo("Mock Title"))
                .withQueryParam("type", equalTo("movie"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("indexerIds", equalTo("3"))
                .willReturn(okJson("""
                        [{"title":"Mock.Title.1080p","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:%s"}]
                        """.formatted("e".repeat(40)))));
        var releases = torrents.forDiscovery(MediaType.MOVIE, 602);
        assertEquals(1, releases.size());
        assertNotNull(releases.getFirst().selectionId());
        provider.verify(3, getRequestedFor(urlPathEqualTo("/api/v1/search")));
        provider.verify(0, getRequestedFor(urlPathEqualTo("/api/v1/indexerstatus")));
    }

    @Test
    void queuesAProtectedProwlarrReleaseThroughTheExistingDownloader() {
        indexers();
        metadataDetail("movie", "title", 600);
        String proxy = provider.baseUrl() + "/3/download?apikey=" + KEY + "&link=privateToken&file=release";
        provider.stubFor(get(urlPathEqualTo("/api/v1/search"))
                .withHeader("X-Api-Key", equalTo(KEY)).withQueryParam("indexerIds", equalTo("3"))
                .withQueryParam("categories", equalTo("2000"))
                .withQueryParam("query", equalTo("Mock Title {year:2022} {imdbid:tt1234600} {tmdbid:600}"))
                .willReturn(okJson("""
                        [
                          {"title":"Mock.Title.1080p.x265","indexer":"Tracker","protocol":"torrent","seeders":14,"infoHash":"%s","downloadUrl":"%s"},
                          {"title":"Duplicate.1080p","protocol":"torrent","seeders":2,"infoHash":"%s","downloadUrl":"%s"},
                          {"title":"Mock.Title.2160p.AV1","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:%s"}
                        ]
                        """.formatted(HASH, proxy, HASH, proxy, "b".repeat(40)))));
        provider.stubFor(get(urlPathEqualTo("/3/download")).withQueryParam("link", equalTo("privateToken"))
                .withQueryParam("apikey", equalTo(KEY)).willReturn(aResponse().withStatus(302)
                        .withHeader("Location", "magnet:?xt=urn:btih:" + HASH + "&tr=https%3A%2F%2Fsecrettracker.test")));

        var releases = torrents.forDiscovery(MediaType.MOVIE, 600);
        assertEquals(2, releases.size());
        assertEquals("1080P", releases.getFirst().resolution());
        assertNull(releases.getLast().seeders());
        assertFalse(releases.toString().contains("privateToken"));
        assertTrue(catalog.list("Mock Title", MediaType.MOVIE, 0, 10).content().isEmpty());
        assertThrows(ApiException.class, () -> torrents.queue("fabricated-selection"));
        var queued = torrents.queue(releases.getFirst().selectionId());
        assertEquals(JobStatus.QUEUED, queued.status());
        assertEquals("Prowlarr torrent", queued.source());
        assertEquals(SourceType.PROWLARR, jobs.get(queued.id()).sourceType());
        assertFalse(jobs.get(queued.id()).source().contains(KEY));
        assertThrows(ApiException.class, () -> torrents.queue(releases.getFirst().selectionId()));
        String catalogId = catalog.ownerOf(queued.id());
        assertEquals(600, catalog.get(catalogId).tmdbId());
        assertEquals(queued.id(), catalog.detail(catalogId).downloads().getFirst().job().id());
        when(transmission.add(any(TorrentPayload.class), anyString()))
                .thenReturn(new TorrentAddResult(new AddedTorrent(1, HASH, "Mock.Title.1080p.x265"), null));
        when(transmission.getTorrents(anyList())).thenReturn(List.of(new TorrentInfo(
                1, HASH, "Mock.Title.1080p.x265", 4, 0.1, false, 5, 15, 100, 90,
                temp.resolve("media/downloads/completed").toString(), 0, null, 0.5,
                List.of(), List.of(), List.of())));
        coordinator.tick();
        verify(transmission).add(argThat(payload -> HASH.equals(payload.hashHint())), anyString());
        assertEquals(JobStatus.DOWNLOADING, jobs.get(queued.id()).status());
    }

    @Test
    void deduplicatesVerifiedIdsPerTypeAndLimitsTvSelectionsToSupportedFormats() {
        indexers();
        metadataDetail("tv", "name", 601);
        var details = metadata.details(MediaType.TV, 601, false);
        var tv = catalog.saveMetadata(details, null, true);
        assertEquals(tv.id(), catalog.saveMetadata(details, null, true).id());
        assertEquals(1, catalog.detail(tv.id()).viewings().size());
        metadataDetail("movie", "title", 601);
        var movie = catalog.saveMetadata(metadata.details(MediaType.MOVIE, 601, false), null, false);
        assertNotEquals(tv.id(), movie.id());
        provider.stubFor(get(urlPathEqualTo("/api/v1/search")).withQueryParam("categories", equalTo("5000"))
                .willReturn(okJson("""
                        [
                          {"title":"Mock.Title.S01E02.1080p","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:%s"},
                          {"title":"Mock.Title.S01E01-E04","protocol":"torrent","magnetUrl":"magnet:?xt=urn:btih:%s"}
                        ]
                        """.formatted("c".repeat(40), "d".repeat(40)))));
        var results = torrents.forCatalog(tv.id());
        assertNotNull(results.getFirst().selectionId());
        assertNull(results.getLast().selectionId());
        assertNotNull(results.getLast().unavailableReason());
    }

    private static MetadataProviders.Filters filters(MetadataProviders.RatingSource source, boolean hideWatched) {
        return new MetadataProviders.Filters(MediaType.MOVIE, "", 2020, null, 7.0, 50L,
                null, source, hideWatched, 1);
    }

    private static void externalId(int id, String imdb) {
        provider.stubFor(get(urlEqualTo("/tmdb/movie/" + id + "/external_ids"))
                .willReturn(okJson("{\"imdb_id\":\"" + imdb + "\"}")));
    }

    private static void omdb(String requestedId, String returnedId, double score) {
        provider.stubFor(get(urlPathEqualTo("/omdb/")).withQueryParam("i", equalTo(requestedId))
                .withQueryParam("apikey", equalTo("mock-omdb-key")).willReturn(okJson("""
                        {"Response":"True","Type":"movie","imdbID":"%s","imdbRating":"%s","imdbVotes":"2,100"}
                        """.formatted(returnedId, score))));
    }

    private static void metadataDetail(String type, String titleField, int id) {
        provider.stubFor(get(urlPathEqualTo("/tmdb/" + type + "/" + id)).willReturn(okJson("""
                {"id":%d,"%s":"Mock Title","release_date":"2022-03-01","first_air_date":"2022-03-01",
                "external_ids":{"imdb_id":"tt1234%d"},"genres":[],"videos":{"results":[]}}
                """.formatted(id, titleField, id))));
    }

    private static void indexers() {
        provider.stubFor(get(urlEqualTo("/api/v1/indexer")).willReturn(okJson("""
                [{"id":3,"protocol":"torrent","enable":true},{"id":4,"protocol":"usenet","enable":true}]
                """)));
    }
}
