package com.mediaimporter.catalog;

import com.mediaimporter.common.ApiException;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.SourceType;
import com.mediaimporter.media.MediaType;
import com.mediaimporter.source.MagnetLink;
import com.mediaimporter.source.SourceInfo;
import com.mediaimporter.source.SourceValidationException;
import com.mediaimporter.source.SourceValidator;
import com.mediaimporter.source.TorrentFetcher;
import com.mediaimporter.source.TorrentPayload;
import org.springframework.beans.factory.annotation.Value;
import org.springframework.http.HttpStatus;
import org.springframework.stereotype.Component;
import tools.jackson.databind.JsonNode;

import java.net.URI;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.Base64;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.regex.Pattern;

@Component
public class ProwlarrClient {
    private static final Pattern PROXY_PATH = Pattern.compile("/(?:api/v1/indexer/)?[1-9][0-9]*/download");
    private static final Pattern PROXY_LINK = Pattern.compile("[a-zA-Z0-9_-]{1,14000}");

    private final ProviderHttp http;
    private final SourceValidator validator;
    private final TorrentFetcher torrentFetcher;
    private final String baseUrl;
    private final String apiKey;
    private final Duration timeout;
    private final String indexerIds;
    private final int maxTorrentBytes;

    ProwlarrClient(ProviderHttp http, SourceValidator validator, TorrentFetcher torrentFetcher,
                   AppProperties properties,
                   @Value("${PROWLARR_BASE_URL:}") String baseUrl, @Value("${PROWLARR_API_KEY:}") String apiKey,
                   @Value("${PROWLARR_TIMEOUT:12s}") Duration timeout,
                   @Value("${PROWLARR_INDEXER_IDS:}") String indexerIds) {
        this.http = http;
        this.validator = validator;
        this.torrentFetcher = torrentFetcher;
        this.baseUrl = baseUrl.strip().replaceAll("/+$", "");
        this.apiKey = apiKey.strip();
        this.timeout = timeout;
        this.indexerIds = indexerIds;
        this.maxTorrentBytes = (int) Math.min(properties.source().maxTorrentBytes(), Integer.MAX_VALUE);
    }

    public boolean enabled() { return !apiKey.isEmpty() && !baseUrl.isEmpty(); }

    JsonNode search(String title, Integer year, MediaType type, String imdbId, Integer tmdbId) {
        if (!enabled()) throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_DISABLED", "Prowlarr is disabled");
        List<Integer> eligible = torrentIndexers();
        Map<String, Object> params = new LinkedHashMap<>();
        String keywords = title.replace('{', ' ').replace('}', ' ').strip();
        String query = keywords;
        if (year != null) query += " {year:" + year + "}";
        if (imdbId != null) query += " {imdbid:" + imdbId + "}";
        if (tmdbId != null) query += " {tmdbid:" + tmdbId + "}";
        params.put("type", type == MediaType.TV ? "tvsearch" : "movie");
        params.put("categories", type == MediaType.TV ? 5000 : 2000);
        params.put("limit", 75);
        params.put("indexerIds", eligible);
        JsonNode results = searchReleases(params, query);
        if (results.isEmpty() && year != null) {
            // Some indexers match the year in a release name as a keyword.
            results = searchReleases(params, keywords + " " + year);
        }
        if (results.isEmpty() && !query.equals(keywords)) {
            results = searchReleases(params, keywords);
        }
        if (results.isEmpty() && indexersUnavailable(eligible)) throw unavailable();
        return results;
    }

    private JsonNode searchReleases(Map<String, Object> params, String query) {
        params.put("query", query);
        JsonNode results = request("/api/v1/search", params);
        if (!results.isArray()) throw unavailable();
        return results;
    }

    private List<Integer> torrentIndexers() {
        List<Integer> selected;
        try {
            selected = Arrays.stream(indexerIds.split(",")).map(String::strip).filter(s -> !s.isEmpty())
                    .map(Integer::valueOf).distinct().toList();
        } catch (NumberFormatException e) {
            throw new ApiException(HttpStatus.SERVICE_UNAVAILABLE, "PROVIDER_CONFIGURATION",
                    "PROWLARR_INDEXER_IDS must contain comma-separated numeric IDs");
        }
        JsonNode rows = request("/api/v1/indexer", Map.of());
        List<Integer> eligible = new ArrayList<>();
        for (JsonNode row : rows) {
            int id = row.path("id").asInt();
            if (id > 0 && "torrent".equalsIgnoreCase(row.path("protocol").asString(""))
                    && row.path("enable").asBoolean(true)
                    && (selected.isEmpty() || selected.contains(id))) eligible.add(id);
        }
        if (eligible.isEmpty()) throw new ApiException(HttpStatus.BAD_GATEWAY, "INDEXER_UNAVAILABLE",
                "Prowlarr has no eligible torrent indexers. Enable one for interactive searches.");
        return eligible;
    }

    private boolean indexersUnavailable(List<Integer> eligible) {
        // Prowlarr can return an empty array after an indexer failure. Check its
        // status endpoint so known outages can be distinguished from no matches.
        try {
            JsonNode statuses = request("/api/v1/indexerstatus", Map.of());
            for (JsonNode status : statuses) {
                if (!eligible.contains(status.path("indexerId").asInt())) continue;
                String disabled = status.path("disabledTill").asString("");
                if (!disabled.isBlank() && Instant.parse(disabled).isAfter(Instant.now())) return true;
            }
        } catch (ApiException | java.time.format.DateTimeParseException ignored) {
            // Older Prowlarr versions may not provide status information.
        }
        return false;
    }

    private JsonNode request(String path, Map<String, ?> params) {
        try {
            return http.json(ProviderHttp.uri(baseUrl, path, params), timeout,
                    "X-Api-Key", apiKey, "Accept", "application/json");
        } catch (ProviderHttp.Failure | IllegalArgumentException e) {
            throw unavailable();
        }
    }

    SourceInfo source(String raw) {
        if (raw == null || raw.isBlank() || raw.length() > 16_384) return null;
        try {
            if (MagnetLink.looksLikeMagnet(raw)) return validator.validate(raw);
            URI candidate = MagnetLink.parseHttpUri(raw);
            URI base = URI.create(baseUrl);
            if (!sameOrigin(candidate, base)) return validator.validate(raw);
            if (!candidate.getRawPath().startsWith(base.getRawPath())) return null;
            String relative = candidate.getRawPath().substring(base.getRawPath().length());
            if (!PROXY_PATH.matcher(relative).matches()) return null;
            String link = queryField(candidate, "link");
            if (!PROXY_LINK.matcher(link).matches()) return null;
            String source = relative + "?link=" + link + "&file=torrent";
            return new SourceInfo(source, SourceType.PROWLARR, "Prowlarr torrent", null);
        } catch (IllegalArgumentException | SourceValidationException ignored) {
            return null;
        }
    }

    public TorrentPayload resolve(String raw) {
        try {
            if (!enabled()) throw new SourceValidationException("Prowlarr is disabled");
            URI saved = URI.create(raw);
            String link = queryField(saved, "link");
            if (saved.isAbsolute() || saved.getRawAuthority() != null
                    || !PROXY_PATH.matcher(saved.getRawPath()).matches() || !PROXY_LINK.matcher(link).matches()) {
                throw new SourceValidationException("Invalid saved Prowlarr source");
            }
            URI uri = ProviderHttp.uri(baseUrl, saved.getRawPath(), Map.of("link", link, "file", "torrent", "apikey", apiKey));
            var response = http.get(uri, timeout, maxTorrentBytes, "Accept", "application/x-bittorrent, */*");
            if (response.statusCode() >= 300 && response.statusCode() < 400) {
                String location = response.headers().firstValue("Location").orElse("");
                if (location.isBlank()) throw new SourceValidationException("Prowlarr returned an empty redirect");
                SourceInfo target = validator.validate(uri.resolve(location).toString());
                if (target.type() == SourceType.MAGNET) return TorrentPayload.magnet(target.raw(), target.torrentHash());
                return metainfo(torrentFetcher.fetch(URI.create(target.raw())));
            }
            if (response.statusCode() != 200) throw new SourceValidationException("Prowlarr torrent is unavailable");
            return metainfo(response.body());
        } catch (ProviderHttp.Failure | IllegalArgumentException e) {
            throw new SourceValidationException("Could not retrieve the saved Prowlarr torrent");
        }
    }

    private static TorrentPayload metainfo(byte[] bytes) {
        if (bytes.length == 0 || bytes[0] != 'd') throw new SourceValidationException("Prowlarr did not return a torrent file");
        return TorrentPayload.metainfo(Base64.getEncoder().encodeToString(bytes));
    }

    private static boolean sameOrigin(URI left, URI right) {
        return left.getScheme().equalsIgnoreCase(right.getScheme()) && left.getHost() != null && right.getHost() != null
                && left.getHost().equalsIgnoreCase(right.getHost()) && port(left) == port(right)
                && left.getUserInfo() == null && right.getUserInfo() == null;
    }

    private static int port(URI uri) {
        return uri.getPort() != -1 ? uri.getPort() : "https".equalsIgnoreCase(uri.getScheme()) ? 443 : 80;
    }

    private static String queryField(URI uri, String field) {
        String query = Objects.requireNonNullElse(uri.getRawQuery(), "");
        return Arrays.stream(query.split("&")).filter(part -> part.startsWith(field + "="))
                .map(part -> part.substring(field.length() + 1)).findFirst().orElse("");
    }

    private static ApiException unavailable() {
        return new ApiException(HttpStatus.BAD_GATEWAY, "INDEXER_UNAVAILABLE",
                "Prowlarr or its indexers are unavailable. Check your connection and indexer settings.");
    }
}
