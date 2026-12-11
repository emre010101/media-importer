package com.mediaimporter.api;

import com.mediaimporter.catalog.CatalogMetadata;
import com.mediaimporter.catalog.CatalogRepository.Item;
import com.mediaimporter.catalog.CatalogService;
import com.mediaimporter.catalog.MetadataProviders;
import com.mediaimporter.catalog.ProwlarrClient;
import com.mediaimporter.catalog.TorrentSearch;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.common.PageResponse;
import com.mediaimporter.job.JobService;
import com.mediaimporter.media.MediaType;
import jakarta.validation.Valid;
import jakarta.validation.constraints.DecimalMax;
import jakarta.validation.constraints.DecimalMin;
import jakarta.validation.constraints.Max;
import jakarta.validation.constraints.Min;
import jakarta.validation.constraints.NotBlank;
import jakarta.validation.constraints.NotNull;
import jakarta.validation.constraints.Size;
import org.springframework.http.CacheControl;
import org.springframework.http.HttpStatus;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.PutMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;

import java.time.Duration;
import java.time.LocalDate;
import java.util.List;

@RestController
@RequestMapping("/api/v1")
public class CatalogController {
    public record ManualTitle(@NotBlank @Size(max = 250) String title, @NotNull MediaType mediaType, Integer year) {}
    public record MetadataTitle(@NotNull MediaType mediaType, @Min(1) int tmdbId,
                                @Size(max = 36) String attachTo, boolean watched) {}
    public record ViewingInput(LocalDate viewedOn, @Size(max = 100) String platform) {}
    public record Capabilities(boolean tmdb, boolean imdb, boolean prowlarr) {}

    private final CatalogService catalog;
    private final MetadataProviders metadata;
    private final ProwlarrClient prowlarr;
    private final TorrentSearch torrents;
    private final JobService jobs;

    public CatalogController(CatalogService catalog, MetadataProviders metadata, ProwlarrClient prowlarr,
                             TorrentSearch torrents, JobService jobs) {
        this.catalog = catalog;
        this.metadata = metadata;
        this.prowlarr = prowlarr;
        this.torrents = torrents;
        this.jobs = jobs;
    }

    @GetMapping("/catalog/capabilities")
    public Capabilities capabilities() {
        return new Capabilities(metadata.tmdbEnabled(), metadata.tmdbEnabled() && metadata.imdbEnabled(), prowlarr.enabled());
    }

    @GetMapping("/catalog")
    public PageResponse<CatalogService.Summary> list(
            @RequestParam(required = false) @Size(max = 250) String q,
            @RequestParam(required = false) MediaType mediaType,
            @RequestParam(defaultValue = "0") @Min(0) int page,
            @RequestParam(defaultValue = "24") @Min(1) @Max(60) int size) {
        return catalog.list(q, mediaType, page, size);
    }

    @PostMapping("/catalog")
    @ResponseStatus(HttpStatus.CREATED)
    public Item manual(@Valid @RequestBody ManualTitle request) {
        return catalog.addManual(request.title(), request.mediaType(), request.year());
    }

    @PostMapping("/catalog/from-metadata")
    public Item fromMetadata(@Valid @RequestBody MetadataTitle request) {
        return catalog.saveMetadata(metadata.details(request.mediaType(), request.tmdbId(), true),
                request.attachTo(), request.watched());
    }

    @GetMapping("/catalog/{id}")
    public CatalogService.Detail detail(@PathVariable String id) {
        return catalog.detail(id);
    }

    @PutMapping("/catalog/{id}/journal")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void journal(@PathVariable String id, @RequestBody CatalogService.Journal journal) {
        catalog.journal(id, journal);
    }

    @PostMapping("/catalog/{id}/watched")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void watched(@PathVariable String id) {
        catalog.markWatched(id);
    }

    @PostMapping("/catalog/{id}/viewings")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void viewing(@PathVariable String id, @Valid @RequestBody ViewingInput viewing) {
        catalog.addViewing(id, viewing.viewedOn(), viewing.platform());
    }

    @PostMapping("/catalog/{id}/imports/{from}")
    @ResponseStatus(HttpStatus.NO_CONTENT)
    public void moveImports(@PathVariable String id, @PathVariable String from) {
        catalog.moveImports(id, from);
    }

    @PostMapping("/catalog/{id}/downloads/{jobId}/queue")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobResponse queueSaved(@PathVariable String id, @PathVariable String jobId) {
        return JobResponse.from(jobs.queueCatalogSource(id, jobId));
    }

    @GetMapping("/catalog/{id}/torrents")
    public List<TorrentSearch.Release> catalogTorrents(@PathVariable String id) {
        return torrents.forCatalog(id);
    }

    @GetMapping("/discover/{type}/{id}/torrents")
    public List<TorrentSearch.Release> discoveryTorrents(@PathVariable MediaType type, @PathVariable @Min(1) int id) {
        return torrents.forDiscovery(type, id);
    }

    @PostMapping("/catalog/torrent-selections/{id}/queue")
    @ResponseStatus(HttpStatus.ACCEPTED)
    public JobResponse queueSelection(@PathVariable String id) {
        return torrents.queue(id);
    }

    @GetMapping("/discover")
    public MetadataProviders.Discovery discover(
            @RequestParam(defaultValue = "MOVIE") MediaType mediaType,
            @RequestParam(required = false) @Size(max = 250) String q,
            @RequestParam(required = false) @Min(1800) @Max(2200) Integer fromYear,
            @RequestParam(required = false) @Min(1800) @Max(2200) Integer toYear,
            @RequestParam(required = false) @DecimalMin("0") @DecimalMax("10") Double minimumRating,
            @RequestParam(required = false) @Min(0) Long minimumVotes,
            @RequestParam(required = false) @Min(1) Integer genre,
            @RequestParam(defaultValue = "TMDB") MetadataProviders.RatingSource ratingSource,
            @RequestParam(defaultValue = "false") boolean hideWatched,
            @RequestParam(defaultValue = "1") @Min(1) @Max(2000) int page) {
        if (fromYear != null && toYear != null && fromYear > toYear) {
            throw ApiException.badRequest("The start year must be on or before the end year");
        }
        return metadata.search(new MetadataProviders.Filters(mediaType, q, fromYear, toYear, minimumRating,
                minimumVotes, genre, ratingSource, hideWatched, page));
    }

    @GetMapping("/discover/genres")
    public List<MetadataProviders.Genre> genres(@RequestParam(defaultValue = "MOVIE") MediaType mediaType) {
        return metadata.genres(mediaType);
    }

    @GetMapping("/discover/{type}/{id}")
    public CatalogMetadata details(@PathVariable MediaType type, @PathVariable @Min(1) int id,
                                   @RequestParam(defaultValue = "false") boolean imdb) {
        return metadata.details(type, id, imdb);
    }

    @GetMapping("/catalog/posters/{name}")
    public ResponseEntity<byte[]> poster(@PathVariable String name) {
        MetadataProviders.Poster poster = metadata.poster(name);
        return ResponseEntity.ok().cacheControl(CacheControl.maxAge(Duration.ofHours(12)).cachePrivate())
                .header("X-Content-Type-Options", "nosniff")
                .contentType(org.springframework.http.MediaType.parseMediaType(poster.contentType())).body(poster.content());
    }
}
