package com.mediaimporter.catalog;

import com.mediaimporter.api.JobResponse;
import com.mediaimporter.catalog.CatalogRepository.Item;
import com.mediaimporter.catalog.CatalogRepository.Viewing;
import com.mediaimporter.common.ApiException;
import com.mediaimporter.common.PageResponse;
import com.mediaimporter.common.PathSafety;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileRepository;
import com.mediaimporter.job.JobRepository;
import com.mediaimporter.job.JobStatus;
import com.mediaimporter.media.MediaPlanner;
import com.mediaimporter.media.MediaPlanningException;
import com.mediaimporter.media.MediaType;
import org.springframework.stereotype.Service;
import org.springframework.transaction.annotation.Transactional;

import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.Normalizer;
import java.time.Clock;
import java.time.LocalDate;
import java.util.List;
import java.util.Locale;
import java.util.Objects;
import java.util.UUID;

@Service
public class CatalogService {
    public record Summary(Item item, boolean available) {}
    public record Match(String id, String title, Integer year, boolean hasDownloads) {}
    public record FileVersion(String path, boolean available) {}
    public record Download(JobResponse job, boolean available, boolean reusable, List<FileVersion> files) {}
    public record Detail(Summary title, List<Viewing> viewings, List<Download> downloads, List<Match> matches) {}
    public record Journal(boolean watched, boolean favourite, boolean watchlist, Double personalRating, String notes) {}

    private final CatalogRepository catalog;
    private final JobRepository jobs;
    private final JobFileRepository files;
    private final MediaPlanner planner;
    private final AppProperties.Media media;
    private final Clock clock;

    CatalogService(CatalogRepository catalog, JobRepository jobs, JobFileRepository files,
                   MediaPlanner planner, AppProperties properties, Clock clock) {
        this.catalog = catalog;
        this.jobs = jobs;
        this.files = files;
        this.planner = planner;
        this.media = properties.media();
        this.clock = clock;
    }

    public Item get(String id) {
        return catalog.find(id).orElseThrow(() -> ApiException.notFound("Catalog title not found"));
    }

    public PageResponse<Summary> list(String query, MediaType type, int page, int size) {
        String key = titleKey(query == null ? "" : query);
        List<Summary> summaries = catalog.list(key, type, size, (long) page * size).stream()
                .map(item -> new Summary(item, jobs.catalogHistory(item.id()).stream().anyMatch(this::available)))
                .toList();
        return PageResponse.of(summaries, page, size, catalog.count(key, type));
    }

    public Detail detail(String id) {
        Item item = get(id);
        List<Download> history = jobs.catalogHistory(id).stream().map(job -> {
            List<FileVersion> versions = fileVersions(job);
            boolean available = versions.stream().anyMatch(FileVersion::available);
            return new Download(JobResponse.from(job), available, reusable(job, available), versions);
        }).toList();
        List<Match> matches = catalog.matchingHints(item, titleKey(item.title())).stream()
                .map(match -> new Match(match.id(), match.title(), match.year(),
                        match.tmdbId() == null && match.imdbId() == null && !jobs.catalogHistory(match.id()).isEmpty())).toList();
        return new Detail(new Summary(item, history.stream().anyMatch(Download::available)),
                catalog.viewings(id), history, matches);
    }

    @Transactional
    public Item addManual(String title, MediaType type, Integer year) {
        if (type == null || title == null || title.isBlank() || title.length() > 250 ||
                (year != null && (year < 1800 || year > 2200))) {
            throw ApiException.badRequest("Provide a media type and a title up to 250 characters with an optional valid year");
        }
        return insert(title.strip(), type, year, null);
    }

    @Transactional
    public Item saveMetadata(CatalogMetadata metadata, String attachTo, boolean watched) {
        List<Item> identified = catalog.identified(metadata.mediaType(), metadata.tmdbId(), metadata.imdbId());
        if (identified.size() > 1 || (attachTo != null && !identified.isEmpty()
                && !identified.getFirst().id().equals(attachTo))) {
            throw ApiException.conflict("These provider identifiers already belong to another catalog entry. Review both entries.");
        }
        Item item = attachTo != null ? get(attachTo) : identified.stream().findFirst().orElse(null);
        if (item == null) {
            item = insert(metadata.title(), metadata.mediaType(), metadata.year(), metadata);
        } else {
            if (item.mediaType() != metadata.mediaType()
                    || (item.tmdbId() != null && !Objects.equals(item.tmdbId(), metadata.tmdbId()))
                    || (item.imdbId() != null && metadata.imdbId() != null && !item.imdbId().equals(metadata.imdbId()))) {
                throw ApiException.conflict("The verified identifiers disagree with this catalog entry");
            }
            // A temporary missing rating or external ID must not erase a saved value.
            if (item.metadata() != null) {
                metadata = metadata.withImdb(metadata.imdbId() == null ? item.imdbId() : metadata.imdbId(),
                        metadata.imdbRating() == null ? item.metadata().imdbRating() : metadata.imdbRating());
            }
            catalog.enrich(item.id(), metadata);
        }
        if (watched) markWatched(item.id());
        return get(item.id());
    }

    private Item insert(String title, MediaType type, Integer year, CatalogMetadata metadata) {
        Item item = new Item(UUID.randomUUID().toString(), type, title, year,
                metadata == null ? null : metadata.tmdbId(), metadata == null ? null : metadata.imdbId(),
                metadata, false, false, false, null, null);
        catalog.insert(item, titleKey(title), clock.instant());
        return item;
    }

    @Transactional
    public void journal(String id, Journal update) {
        Item item = get(id);
        if ((update.personalRating() != null && (!Double.isFinite(update.personalRating())
                || update.personalRating() < 0 || update.personalRating() > 10))
                || (update.notes() != null && update.notes().length() > 4000)) {
            throw ApiException.badRequest("Use a personal rating from 0 to 10 and notes up to 4000 characters");
        }
        catalog.updateJournal(id, update.watched(), update.favourite(), update.watchlist(),
                update.personalRating(), clean(update.notes()));
        if (update.watched() && !item.watched()) recordViewing(id, null, null);
    }

    @Transactional
    public void markWatched(String id) {
        get(id);
        if (catalog.markWatched(id, true) > 0) recordViewing(id, null, null);
    }

    @Transactional
    public void addViewing(String id, LocalDate viewedOn, String platform) {
        get(id);
        if (platform != null && platform.length() > 100) {
            throw ApiException.badRequest("Viewing location must be at most 100 characters");
        }
        catalog.markWatched(id, true);
        recordViewing(id, viewedOn, clean(platform));
    }

    private void recordViewing(String id, LocalDate viewedOn, String platform) {
        catalog.addViewing(id, new Viewing(UUID.randomUUID().toString(), viewedOn, platform, clock.instant()));
    }

    @Transactional
    public void moveImports(String to, String from) {
        Item destination = get(to);
        Item origin = get(from);
        if (to.equals(from) || origin.mediaType() != destination.mediaType()
                || !titleKey(origin.title()).equals(titleKey(destination.title()))
                || (origin.year() != null && destination.year() != null && !origin.year().equals(destination.year()))
                || origin.tmdbId() != null || origin.imdbId() != null) {
            throw ApiException.conflict("Only a matching entry without verified identifiers can transfer its downloads");
        }
        catalog.moveImports(from, to);
    }

    public List<Integer> watchedTmdbIds(MediaType type, List<Integer> ids) {
        return catalog.watchedTmdbIds(type, ids);
    }

    public String ownerOf(String jobId) {
        return catalog.jobOwner(jobId).orElse(null);
    }

    public void linkJob(Job job, String id) {
        if (get(id).mediaType() != job.mediaType()) {
            throw ApiException.conflict("Download type does not match the catalog title");
        }
        catalog.linkJob(job.id(), id);
    }

    @Transactional
    public void linkCompleted(Job job) {
        if (job.status() != JobStatus.COMPLETED) return;
        Path path = recordedPath(job);
        if (path == null) return;
        Path root = root(job.mediaType());
        String key = job.mediaType() == MediaType.TV
                ? root.relativize(path).getName(0).toString() : root.relativize(path).toString().replace('\\', '/');
        String owner = ownerOf(job.id());
        if (owner == null) {
            owner = catalog.locationOwner(job.mediaType(), key).orElse(null);
            if (owner == null) {
                String title = job.resolvedTitle() == null ? job.titleHint() : job.resolvedTitle();
                if (title == null || title.isBlank()) return;
                owner = insert(title, job.mediaType(), job.resolvedYear(), null).id();
            }
            catalog.linkJob(job.id(), owner);
        }
        catalog.bindLocation(job.mediaType(), key, owner);
    }

    public boolean canReuse(Job job) {
        return reusable(job, available(job));
    }

    private boolean reusable(Job job, boolean available) {
        return (job.status() == JobStatus.COMPLETED || job.status() == JobStatus.CANCELLED)
                && !available && job.source() != null && !job.source().isBlank();
    }

    private boolean available(Job job) {
        if (job.status() != JobStatus.COMPLETED || job.movieDeletedAt() != null) return false;
        Path path = recordedPath(job);
        return path != null && (fileExists(job, path) || (job.mediaType() == MediaType.TV
                && fileVersions(job).stream().anyMatch(FileVersion::available)));
    }

    private List<FileVersion> fileVersions(Job job) {
        List<Path> paths = publishedPaths(job);
        return paths.stream().map(path -> new FileVersion(path.toString(),
                job.movieDeletedAt() == null && fileExists(job, path))).toList();
    }

    private List<Path> publishedPaths(Job job) {
        if (job.status() != JobStatus.COMPLETED) return List.of();
        Path primary = recordedPath(job);
        if (primary == null) return List.of();
        if (job.mediaType() == MediaType.TV) {
            Path root = root(job.mediaType());
            try {
                List<Path> plans = planner.plan(job, files.findByJobId(job.id())).stream()
                        .map(plan -> root.resolve(plan.directoryName()).resolve(plan.videoName()).normalize()).toList();
                if (!plans.isEmpty() && plans.getFirst().equals(primary)) return plans;
            } catch (MediaPlanningException | IllegalArgumentException ignored) {
                // Older histories can contain only the primary path.
            }
        }
        return List.of(primary);
    }

    private boolean fileExists(Job job, Path path) {
        Path root = root(job.mediaType());
        try {
            Path safe = PathSafety.resolveWithin(root, root.relativize(path).toString());
            return Files.isRegularFile(safe, LinkOption.NOFOLLOW_LINKS);
        } catch (IllegalArgumentException | SecurityException e) {
            return false;
        }
    }

    private Path recordedPath(Job job) {
        if (job.libraryPath() == null) return null;
        Path root = root(job.mediaType());
        try {
            Path path = Path.of(job.libraryPath()).toAbsolutePath().normalize();
            int minimumSegments = job.mediaType() == MediaType.TV ? 3 : 1;
            return PathSafety.isWithin(root, path) && root.relativize(path).getNameCount() >= minimumSegments
                    ? path : null;
        } catch (IllegalArgumentException e) {
            return null;
        }
    }

    private Path root(MediaType type) {
        return (type == MediaType.TV ? media.showsDir() : media.moviesDir()).toAbsolutePath().normalize();
    }

    private static String clean(String value) {
        return value == null || value.isBlank() ? null : value.strip();
    }

    private static String titleKey(String title) {
        return Normalizer.normalize(title, Normalizer.Form.NFKC).strip().replaceAll("\\s+", " ")
                .toLowerCase(Locale.ROOT);
    }
}
