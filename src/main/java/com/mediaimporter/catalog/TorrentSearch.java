package com.mediaimporter.catalog;

import com.mediaimporter.api.JobResponse;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.common.Redactor;
import com.mediaimporter.job.JobService;
import com.mediaimporter.media.MediaType;
import com.mediaimporter.source.SourceInfo;
import org.springframework.stereotype.Service;
import org.springframework.transaction.support.TransactionTemplate;
import tools.jackson.databind.JsonNode;

import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.regex.Pattern;

@Service
public class TorrentSearch {
    public record Release(String selectionId, String name, String indexer, String resolution, String codec,
                          Long size, Long seeders, Long leechers, String unavailableReason) {}
    private record Target(String catalogId, MediaType type, String title, Integer year,
                          Integer tmdbId, String imdbId, CatalogMetadata metadata) {}
    private record Option(Release release, SourceInfo source, String hash) {}
    private record Selection(Target target, SourceInfo source, Instant expiresAt) {}

    private static final Duration SELECTION_TTL = Duration.ofMinutes(10);
    private static final int MAX_SELECTIONS = 1000;
    private static final Pattern RESOLUTION = Pattern.compile("(?i)\\b(2160p|1080p|1080i|720p|576p|480p|4k|8k)\\b");
    private static final Pattern CODEC = Pattern.compile("(?i)\\b([xh][ ._-]?26[45]|hevc|avc|av1|vp9|xvid)\\b");
    private static final Pattern TV_FORMAT = Pattern.compile("(?i)(?<![a-z0-9])(?:S\\d{1,2}(?:E\\d{1,3})?|Season[ ._-]+\\d{1,2})(?![a-z0-9])");
    private static final Pattern TV_RANGE = Pattern.compile(
            "(?i)(?:S\\d{1,2}E\\d{1,3}(?:E\\d|[ ._]*-+[ ._]*(?:S\\d|E?\\d{1,3}(?![a-z0-9])))"
            + "|(?:S|Season[ ._-]+)\\d{1,2}[ ._]*-+[ ._]*(?:S\\d|\\d{1,2}(?![a-z0-9])))");

    private final LinkedHashMap<String, Selection> selections = new LinkedHashMap<>();
    private final ProwlarrClient prowlarr;
    private final MetadataProviders metadata;
    private final CatalogService catalog;
    private final JobService jobs;
    private final TransactionTemplate transaction;
    private final Clock clock;

    TorrentSearch(ProwlarrClient prowlarr, MetadataProviders metadata, CatalogService catalog, JobService jobs,
                  TransactionTemplate transaction, Clock clock) {
        this.prowlarr = prowlarr;
        this.metadata = metadata;
        this.catalog = catalog;
        this.jobs = jobs;
        this.transaction = transaction;
        this.clock = clock;
    }

    public List<Release> forCatalog(String id) {
        var item = catalog.get(id);
        return search(new Target(id, item.mediaType(), item.title(), item.year(), item.tmdbId(), item.imdbId(), null));
    }

    public List<Release> forDiscovery(MediaType type, int tmdbId) {
        if (!prowlarr.enabled()) throw new ApiException(org.springframework.http.HttpStatus.SERVICE_UNAVAILABLE,
                "PROVIDER_DISABLED", "Prowlarr is disabled");
        var item = metadata.details(type, tmdbId, false);
        return search(new Target(null, type, item.title(), item.year(), tmdbId, item.imdbId(), item));
    }

    private List<Release> search(Target target) {
        JsonNode rows = prowlarr.search(target.title(), target.year(), target.type(), target.imdbId(), target.tmdbId());
        List<Option> options = new ArrayList<>();
        for (JsonNode row : rows) {
            if (!"torrent".equalsIgnoreCase(row.path("protocol").asString(""))) continue;
            String title = label(row, "title");
            if (title == null) continue;
            SourceInfo source = prowlarr.source(row.path("magnetUrl").asString(""));
            if (source == null) source = prowlarr.source(row.path("downloadUrl").asString(""));
            String hash = row.path("infoHash").asString("").toLowerCase(Locale.ROOT);
            if (!hash.matches("[a-f0-9]{40}|[a-f0-9]{64}")) hash = source == null ? null : source.torrentHash();
            String blocked = null;
            if (source == null) blocked = "No supported torrent link";
            if (target.type() == MediaType.TV && !supportedTv(title)) {
                blocked = "Choose a release labelled with one season or a single S01E01 episode";
            }
            Release release = new Release(blocked == null ? UUID.randomUUID().toString() : null, title,
                    label(row, "indexer"), match(RESOLUTION, title), match(CODEC, title),
                    nonnegative(row, "size"), nonnegative(row, "seeders"), nonnegative(row, "leechers"), blocked);
            options.add(new Option(release, source, hash));
            if (options.size() >= 75) break;
        }
        options.sort(Comparator.comparing((Option o) -> o.release().selectionId() == null)
                .thenComparing(o -> o.release().seeders(), Comparator.nullsLast(Comparator.reverseOrder())));
        HashSet<String> seen = new HashSet<>();
        List<Option> distinct = options.stream().filter(o -> o.hash() == null || seen.add(o.hash())).toList();
        remember(target, distinct);
        return distinct.stream().map(Option::release).toList();
    }

    private synchronized void remember(Target target, List<Option> options) {
        Instant now = clock.instant();
        selections.values().removeIf(selection -> !selection.expiresAt().isAfter(now));
        for (Option option : options) {
            String id = option.release().selectionId();
            if (id == null) continue;
            if (selections.size() >= MAX_SELECTIONS) selections.pollFirstEntry();
            selections.put(id, new Selection(target, option.source(), now.plus(SELECTION_TTL)));
        }
    }

    public JobResponse queue(String id) {
        Selection selection;
        synchronized (this) {
            selection = selections.get(id);
        }
        if (selection == null) throw expired();
        synchronized (selection) {
            synchronized (this) {
                if (!selections.containsKey(id) || !selection.expiresAt().isAfter(clock.instant())) throw expired();
            }
            JobResponse response = transaction.execute(status -> {
                Target target = selection.target();
                String catalogId = target.catalogId() != null ? target.catalogId()
                        : catalog.saveMetadata(target.metadata(), null, false).id();
                return JobResponse.from(jobs.createFromCatalog(catalogId, selection.source()));
            });
            synchronized (this) {
                selections.remove(id);
            }
            return response;
        }
    }

    private static ApiException expired() {
        return ApiException.conflict("Torrent selection expired or was already queued. Search again to choose a release.");
    }

    private static String label(JsonNode row, String field) {
        String text = Redactor.message(row.path(field).asString(""));
        return text.isBlank() ? null : text;
    }

    private static Long nonnegative(JsonNode row, String field) {
        long value = row.path(field).asLong(-1);
        return value < 0 ? null : value;
    }

    private static String match(Pattern expression, String title) {
        var matcher = expression.matcher(title);
        return matcher.find() ? matcher.group().toUpperCase(Locale.ROOT) : null;
    }

    private static boolean supportedTv(String title) {
        return TV_FORMAT.matcher(title).results().limit(2).count() == 1 && !TV_RANGE.matcher(title).find();
    }
}
