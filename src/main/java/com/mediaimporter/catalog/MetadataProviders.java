package com.mediaimporter.catalog;

import com.mediaimporter.catalog.CatalogMetadata.Rating;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.media.MediaType;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Service;
import tools.jackson.databind.JsonNode;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.Semaphore;
import java.util.regex.Pattern;

@Service
public class MetadataProviders {
    public enum RatingSource { TMDB, IMDB }
    public record Filters(MediaType mediaType, String q, Integer fromYear, Integer toYear,
                          Double minimumRating, Long minimumVotes, Integer genre,
                          RatingSource ratingSource, boolean hideWatched, int page) {}
    public record Discovery(List<CatalogMetadata> results, int page, boolean hasMore,
                            int candidates, int imdbRated, int imdbUnavailable) {}
    public record Genre(int id, String name) {}
    public record Poster(byte[] content, String contentType) {}

    private static final Pattern POSTER = Pattern.compile("[a-zA-Z0-9_-]{1,100}\\.(?:jpg|jpeg|png|webp)");
    private static final Pattern YOUTUBE = Pattern.compile("[a-zA-Z0-9_-]{11}");
    private static final Pattern IMDB_ID = Pattern.compile("tt[0-9]{5,12}");
    private static final int IMDB_BATCH = 5;
    private static final int TMDB_PAGE_SIZE = 20;

    private final ProviderHttp http;
    private final CatalogService catalog;
    private final String tmdbBase;
    private final String imageBase;
    private final String omdbBase;
    private final String tmdbToken;
    private final String omdbKey;
    private final Duration tmdbTimeout;
    private final Duration omdbTimeout;
    private final Semaphore imdbSearches = new Semaphore(3);

    MetadataProviders(ProviderHttp http, CatalogService catalog,
                      @Value("${TMDB_READ_TOKEN:}") String tmdbToken,
                      @Value("${OMDB_API_KEY:}") String omdbKey,
                      @Value("${app.catalog.tmdb-base:https://api.themoviedb.org/3}") String tmdbBase,
                      @Value("${app.catalog.tmdb-images:https://image.tmdb.org/t/p/w342}") String imageBase,
                      @Value("${app.catalog.omdb-base:https://www.omdbapi.com}") String omdbBase,
                      @Value("${TMDB_TIMEOUT:3s}") Duration tmdbTimeout,
                      @Value("${OMDB_TIMEOUT:2s}") Duration omdbTimeout) {
        this.http = http;
        this.catalog = catalog;
        this.tmdbToken = tmdbToken.strip();
        this.omdbKey = omdbKey.strip();
        this.tmdbBase = tmdbBase;
        this.imageBase = imageBase;
        this.omdbBase = omdbBase;
        this.tmdbTimeout = tmdbTimeout;
        this.omdbTimeout = omdbTimeout;
    }

    public boolean tmdbEnabled() { return !tmdbToken.isBlank(); }
    public boolean imdbEnabled() { return !omdbKey.isBlank(); }

    public Discovery search(Filters f) {
        boolean imdb = f.ratingSource() == RatingSource.IMDB;
        if (imdb && !imdbEnabled()) throw disabled("IMDb ratings via OMDb");
        if (imdb && !imdbSearches.tryAcquire()) {
            throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "PROVIDER_BUSY", "IMDb searches are busy. Try again shortly.");
        }
        try {
            return searchPage(f, imdb);
        } finally {
            if (imdb) imdbSearches.release();
        }
    }

    private Discovery searchPage(Filters f, boolean imdb) {
        boolean textSearch = f.q() != null && !f.q().isBlank();
        int batchesPerPage = TMDB_PAGE_SIZE / IMDB_BATCH;
        int upstreamPage = imdb ? (f.page() - 1) / batchesPerPage + 1 : f.page();
        if (upstreamPage > 500) throw ApiException.badRequest("Discovery supports up to 500 TMDB pages");
        Map<String, Object> query = new LinkedHashMap<>();
        query.put("page", upstreamPage);
        query.put("include_adult", false);
        if (textSearch) {
            query.put("query", f.q().strip());
        } else {
            String date = f.mediaType() == MediaType.TV ? "first_air_date" : "primary_release_date";
            if (f.fromYear() != null) query.put(date + ".gte", f.fromYear() + "-01-01");
            if (f.toYear() != null) query.put(date + ".lte", f.toYear() + "-12-31");
            if (f.genre() != null) query.put("with_genres", f.genre());
            if (!imdb && f.minimumRating() != null) query.put("vote_average.gte", f.minimumRating());
            if (!imdb && f.minimumVotes() != null) query.put("vote_count.gte", f.minimumVotes());
        }
        JsonNode response = tmdb((textSearch ? "/search/" : "/discover/") + path(f.mediaType()), query);
        List<JsonNode> raw = new ArrayList<>();
        array(response, "results").forEach(raw::add);
        int offset = imdb ? (f.page() - 1) % batchesPerPage * IMDB_BATCH : 0;
        List<CatalogMetadata> candidates = raw.stream().skip(offset).limit(imdb ? IMDB_BATCH : TMDB_PAGE_SIZE)
                .filter(row -> row.path("id").asInt(0) > 0 && !row.path("adult").asBoolean(false))
                .map(row -> read(row, f.mediaType())).filter(item -> !item.title().isBlank()).toList();
        List<Integer> watched = f.hideWatched() ? catalog.watchedTmdbIds(f.mediaType(),
                candidates.stream().map(CatalogMetadata::tmdbId).toList()) : List.of();
        List<CatalogMetadata> results = new ArrayList<>();
        int rated = 0;
        int unavailable = 0;
        boolean quota = false;
        for (CatalogMetadata item : candidates) {
            if (watched.contains(item.tmdbId()) || !matches(item, f)) continue;
            if (imdb) {
                if (quota) {
                    unavailable++;
                    continue;
                }
                try {
                    String id = imdbId(tmdb("/" + path(item.mediaType()) + "/" + item.tmdbId() + "/external_ids", Map.of()));
                    item = item.withImdb(id, omdb(id, item.mediaType()));
                } catch (ProviderHttp.Failure e) {
                    unavailable++;
                    quota = e.status() == 429 || e.status() == 401 || e.status() == 403 || e.status() == 504;
                    continue;
                } catch (ApiException e) {
                    unavailable++;
                    quota = true;
                    continue;
                }
                if (item.imdbRating() != null) rated++;
            }
            Rating rating = imdb ? item.imdbRating() : item.tmdbRating();
            if ((!imdb || rating != null) && meetsRating(rating, f)) results.add(item);
        }
        boolean more = (imdb && offset + IMDB_BATCH < raw.size())
                || upstreamPage < Math.min(500, response.path("total_pages").asInt(0));
        return new Discovery(results, f.page(), more, candidates.size(), rated, unavailable);
    }

    public List<Genre> genres(MediaType type) {
        List<Genre> genres = new ArrayList<>();
        for (JsonNode node : array(tmdb("/genre/" + path(type) + "/list", Map.of()), "genres")) {
            genres.add(new Genre(node.path("id").asInt(), node.path("name").asString("")));
        }
        return genres;
    }

    public CatalogMetadata details(MediaType type, int id, boolean includeImdbRating) {
        JsonNode result = tmdb("/" + path(type) + "/" + id, Map.of("append_to_response", "external_ids,videos"));
        CatalogMetadata metadata = read(result, type);
        if (!Integer.valueOf(id).equals(metadata.tmdbId()) || metadata.title().isBlank()
                || result.path("adult").asBoolean(false)) {
            throw ApiException.notFound("TMDB title not found");
        }
        if (includeImdbRating && imdbEnabled()) {
            try {
                metadata = metadata.withImdb(metadata.imdbId(), omdb(metadata.imdbId(), type));
            } catch (ProviderHttp.Failure ignored) {
                // TMDB metadata remains usable if the optional rating provider is unavailable.
            }
        }
        return metadata;
    }

    public Poster poster(String name) {
        if (!POSTER.matcher(name).matches()) throw ApiException.notFound("Poster not found");
        try {
            var response = http.get(ProviderHttp.uri(imageBase, "/" + name, Map.of()),
                    tmdbTimeout, 1024 * 1024);
            String type = response.headers().firstValue("Content-Type").orElse("").split(";")[0];
            if (response.statusCode() == 200 && List.of("image/jpeg", "image/png", "image/webp").contains(type)) {
                return new Poster(response.body(), type);
            }
        } catch (ProviderHttp.Failure ignored) {
            // An unavailable poster falls back to the placeholder.
        }
        throw ApiException.notFound("Poster not available");
    }

    private JsonNode tmdb(String path, Map<String, ?> query) {
        if (!tmdbEnabled()) throw disabled("TMDB");
        try {
            return http.json(ProviderHttp.uri(tmdbBase, path, query), tmdbTimeout,
                    "Authorization", "Bearer " + tmdbToken, "Accept", "application/json");
        } catch (ProviderHttp.Failure e) {
            if (e.status() == 404) throw ApiException.notFound("TMDB title not found");
            if (e.status() == 429) throw new ApiException(HttpStatus.TOO_MANY_REQUESTS, "PROVIDER_QUOTA",
                    "TMDB is rate limiting requests. Try again later.");
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PROVIDER_UNAVAILABLE", "TMDB unavailable. Check your token and connection.");
        }
    }

    private Rating omdb(String id, MediaType type) {
        if (id == null) return null;
        JsonNode result = http.json(ProviderHttp.uri(omdbBase, "/", Map.of("i", id, "apikey", omdbKey)),
                omdbTimeout, "Accept", "application/json");
        if (!"True".equalsIgnoreCase(result.path("Response").asString(""))) {
            String error = result.path("Error").asString("").toLowerCase(java.util.Locale.ROOT);
            if (error.contains("not found") || error.contains("incorrect imdb id")) return null;
            throw new ProviderHttp.Failure(429);
        }
        if (!id.equals(result.path("imdbID").asString("")) ||
                !(type == MediaType.TV ? "series" : "movie").equals(result.path("Type").asString(""))) return null;
        try {
            double value = Double.parseDouble(result.path("imdbRating").asString(""));
            if (!Double.isFinite(value) || value < 0 || value > 10) return null;
            String voteText = result.path("imdbVotes").asString("").replace(",", "");
            Long votes = voteText.matches("[0-9]{1,18}") ? Long.valueOf(voteText) : null;
            return new Rating(value, votes, "IMDb (via OMDb)");
        } catch (NumberFormatException e) {
            return null;
        }
    }

    private static boolean matches(CatalogMetadata item, Filters filters) {
        Integer year = item.year();
        return (filters.fromYear() == null || (year != null && year >= filters.fromYear()))
                && (filters.toYear() == null || (year != null && year <= filters.toYear()))
                && (filters.genre() == null || item.genreIds().contains(filters.genre()));
    }

    private static boolean meetsRating(Rating rating, Filters f) {
        return (f.minimumRating() == null || (rating != null && rating.value() >= f.minimumRating()))
                && (f.minimumVotes() == null || f.minimumVotes() == 0
                || (rating != null && rating.votes() != null && rating.votes() >= f.minimumVotes()));
    }

    private static CatalogMetadata read(JsonNode row, MediaType type) {
        boolean tv = type == MediaType.TV;
        String title = row.path(tv ? "name" : "title").asString("").strip();
        String date = row.path(tv ? "first_air_date" : "release_date").asString("");
        Integer year = date.matches("[0-9]{4}-[0-9]{2}-[0-9]{2}") ? Integer.valueOf(date.substring(0, 4)) : null;
        String poster = row.path("poster_path").asString("").replaceFirst("^/", "");
        List<Integer> genreIds = new ArrayList<>();
        List<String> genres = new ArrayList<>();
        for (JsonNode genre : row.path("genres")) {
            genreIds.add(genre.path("id").asInt());
            genres.add(genre.path("name").asString(""));
        }
        for (JsonNode genre : row.path("genre_ids")) genreIds.add(genre.asInt());
        int runtime = tv ? row.path("episode_run_time").path(0).asInt(0) : row.path("runtime").asInt(0);
        long votes = row.path("vote_count").asLong(0);
        double score = row.path("vote_average").asDouble(-1);
        Rating tmdb = votes > 0 && score >= 0 && score <= 10 ? new Rating(score, votes, "TMDB") : null;
        String trailer = null;
        for (JsonNode video : row.path("videos").path("results")) {
            String key = video.path("key").asString("");
            if ("YouTube".equals(video.path("site").asString()) && "Trailer".equals(video.path("type").asString())
                    && YOUTUBE.matcher(key).matches()) {
                trailer = key;
                if (video.path("official").asBoolean(false)) break;
            }
        }
        return new CatalogMetadata(type, title, year, row.path("id").asInt(0), imdbId(row.path("external_ids")),
                row.path("overview").asString(""), genres, genreIds, runtime > 0 ? runtime : null,
                POSTER.matcher(poster).matches() ? poster : null, trailer, tmdb, null);
    }

    private static String imdbId(JsonNode node) {
        String id = node.path("imdb_id").asString("");
        return IMDB_ID.matcher(id).matches() ? id : null;
    }

    private static JsonNode array(JsonNode node, String field) {
        JsonNode value = node.path(field);
        if (!value.isArray()) {
            throw new ApiException(HttpStatus.BAD_GATEWAY, "PROVIDER_UNAVAILABLE", "TMDB sent an invalid response");
        }
        return value;
    }

    private static ApiException disabled(String name) {
        return new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_DISABLED", name + " is disabled");
    }

    private static String path(MediaType type) { return type == MediaType.TV ? "tv" : "movie"; }
}
