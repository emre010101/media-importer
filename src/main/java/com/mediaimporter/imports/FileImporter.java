package com.mediaimporter.imports;

import com.mediaimporter.common.PathSafety;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.media.MediaPlan;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.nio.channels.FileChannel;
import java.nio.file.AtomicMoveNotSupportedException;
import java.nio.file.FileAlreadyExistsException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.StandardCopyOption;
import java.nio.file.attribute.BasicFileAttributes;
import java.security.DigestInputStream;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.ArrayList;
import java.util.HexFormat;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.UUID;

/**
 * Copies every file into a hidden staging directory, verifies each copy with
 * SHA-256, and only then publishes the complete movie directory into the
 * library with an atomic rename. Downloads are never modified until the
 * library copy is safely in place, so a crash or full disk cannot lose data or
 * leave partial files in the library.
 */
@Component
public class FileImporter {

    private static final Logger log = LoggerFactory.getLogger(FileImporter.class);
    private static final String INCOMING = ".media-importer-incoming";

    private final AppProperties properties;

    public FileImporter(AppProperties properties) {
        this.properties = properties;
    }

    public ImportResult importPlan(Job job, MediaPlan plan, List<JobFileInfo> files) throws IOException {
        Path completed = properties.media().completedDir().toAbsolutePath().normalize();
        Path movies = properties.media().moviesDir().toAbsolutePath().normalize();
        Path targetDirectory = PathSafety.resolveWithin(movies, plan.directoryName());
        Path targetVideo = safeTarget(targetDirectory, plan.videoName());
        List<PlannedCopy> copies = plannedCopies(plan, files, targetDirectory);

        checkTarget(targetDirectory);
        long required = copies.stream().mapToLong(copy -> copy.source().size()).sum();
        checkFreeSpace(movies, required);

        Path incoming = PathSafety.resolveWithin(movies, INCOMING);
        Files.createDirectories(incoming);
        if (Files.isSymbolicLink(incoming)) {
            throw new ImportConflictException("Import staging directory is a symbolic link");
        }
        Path stagingRoot = PathSafety.resolveWithin(incoming, job.id());
        deleteQuietly(stagingRoot);
        Path stagingDirectory = PathSafety.resolveWithin(stagingRoot, plan.directoryName());
        Files.createDirectory(stagingRoot);

        try {
            Files.createDirectory(stagingDirectory);
            for (PlannedCopy copy : copies) {
                copyVerified(completed, copy, safeTarget(stagingDirectory, copy.target().getFileName().toString()));
            }
            Path owner = stagingDirectory.resolve(LibraryOwnership.MARKER);
            Files.writeString(owner, job.id());
            forceToDisk(owner);
            checkTarget(targetDirectory);
            Files.move(stagingDirectory, targetDirectory, StandardCopyOption.ATOMIC_MOVE);
        } catch (IOException | RuntimeException e) {
            deleteQuietly(stagingRoot);
            throw e;
        }

        for (PlannedCopy copy : copies) {
            try {
                Path source = resolveSource(completed, copy.source().path());
                Files.deleteIfExists(source);
                PathSafety.deleteEmptyParents(source.getParent(), completed);
            } catch (IOException | RuntimeException e) {
                log.warn("Imported job {} but could not remove source file {}: {}",
                        job.id(), copy.source().path(), e.getMessage());
            }
        }
        deleteQuietly(stagingRoot);

        log.info("Imported job {} into {}", job.id(), targetDirectory.getFileName());
        return new ImportResult(targetVideo.toString(), targetDirectory.toString(), required);
    }

    public String importEpisodes(Job job, List<MediaPlan> plans, List<JobFileInfo> files) throws IOException {
        Path shows = properties.media().showsDir().toAbsolutePath().normalize();
        Path staging = episodeStaging(job);
        Path ready = staging.resolve("ready");
        boolean staged = Files.isRegularFile(ready, LinkOption.NOFOLLOW_LINKS);
        List<PlannedCopy> copies = new ArrayList<>();
        var targetNames = new HashSet<String>();
        for (MediaPlan plan : plans) {
            Path directory = PathSafety.resolveWithin(shows, plan.directoryName());
            List<PlannedCopy> episode = plannedCopies(plan, files, directory);
            // Link sidecars before the video becomes visible to a library scan.
            copies.addAll(episode.subList(1, episode.size()));
            copies.add(episode.getFirst());
        }

        for (int i = 0; i < copies.size(); i++) {
            PlannedCopy copy = copies.get(i);
            Path target = PathSafety.resolveWithin(shows, shows.relativize(copy.target()).toString());
            if (!targetNames.add(target.toString().toLowerCase(Locale.ROOT))) {
                throw new ImportConflictException("Multiple torrent files map to the same TV library path");
            }
            if (!Files.notExists(target, LinkOption.NOFOLLOW_LINKS)
                    && (!staged || !isPublishedCopy(stagedEpisodeFile(staging, i), target))) {
                throw new ImportConflictException("TV library file already exists: " + target.getFileName());
            }
        }

        String manifest = copies.stream()
                .map(copy -> copy.source().fileIndex() + ":" + copy.source().size() + ":" + shows.relativize(copy.target()))
                .collect(java.util.stream.Collectors.joining("\n"));
        if (staged) {
            if (!Files.readString(ready).equals(manifest)) {
                throw new ImportConflictException("An interrupted TV import must resume with the original episode selection");
            }
        } else {
            checkFreeSpace(shows, copies.stream().mapToLong(copy -> copy.source().size()).sum());
            deleteQuietly(staging);
            Files.createDirectories(staging);
            Path completed = properties.media().completedDir().toAbsolutePath().normalize();
            for (int i = 0; i < copies.size(); i++) {
                copyVerified(completed, copies.get(i), stagedEpisodeFile(staging, i));
            }
            Path temporary = Files.writeString(staging.resolve("manifest"), manifest);
            forceToDisk(temporary);
            Files.move(temporary, ready, StandardCopyOption.ATOMIC_MOVE);
        }

        for (int i = 0; i < copies.size(); i++) {
            PlannedCopy copy = copies.get(i);
            Path target = PathSafety.resolveWithin(shows, shows.relativize(copy.target()).toString());
            Path verified = stagedEpisodeFile(staging, i);
            if (!Files.isRegularFile(verified, LinkOption.NOFOLLOW_LINKS) || Files.size(verified) != copy.source().size()) {
                throw new ImportConflictException("A verified TV staging file is missing or changed");
            }
            Files.createDirectories(target.getParent());
            try {
                // A hard link exposes a complete file and atomically refuses existing names.
                Files.createLink(target, verified);
            } catch (FileAlreadyExistsException e) {
                if (!isPublishedCopy(verified, target)) {
                    throw new ImportConflictException("TV library file already exists: " + target.getFileName());
                }
            } catch (UnsupportedOperationException e) {
                throw new ImportConflictException("The TV library filesystem must support hard links");
            }
        }

        MediaPlan first = plans.getFirst();
        return shows.resolve(first.directoryName()).resolve(first.videoName()).toString();
    }

    public void clearEpisodeStaging(Job job) {
        deleteQuietly(episodeStaging(job));
    }

    private Path episodeStaging(Job job) {
        Path incoming = PathSafety.resolveWithin(properties.media().showsDir(), INCOMING);
        return PathSafety.resolveWithin(incoming, job.id());
    }

    private static Path stagedEpisodeFile(Path staging, int index) {
        return PathSafety.resolveWithin(staging, Integer.toString(index));
    }

    private static boolean isPublishedCopy(Path verified, Path target) throws IOException {
        return Files.isRegularFile(verified, LinkOption.NOFOLLOW_LINKS)
                && Files.isRegularFile(target, LinkOption.NOFOLLOW_LINKS) && Files.isSameFile(verified, target);
    }

    private static List<PlannedCopy> plannedCopies(MediaPlan plan, List<JobFileInfo> files, Path targetDirectory) {
        JobFileInfo selected = files.stream()
                .filter(file -> file.fileIndex() == plan.selectedFileIndex())
                .findFirst()
                .orElseThrow(() -> new ImportConflictException("Selected video file is no longer known"));
        if (!selected.wanted() || !MediaNamingSupport.isVideo(selected.path())) {
            throw new ImportConflictException("Selected file is not a wanted video file");
        }
        List<PlannedCopy> copies = new ArrayList<>();
        copies.add(new PlannedCopy(selected, safeTarget(targetDirectory, plan.videoName())));
        for (MediaPlan.SubtitleTarget subtitle : plan.subtitles()) {
            JobFileInfo source = files.stream()
                    .filter(file -> file.fileIndex() == subtitle.fileIndex())
                    .findFirst()
                    .orElseThrow(() -> new ImportConflictException(
                            "Subtitle file index " + subtitle.fileIndex() + " is no longer known"));
            Path target = safeTarget(targetDirectory, plan.subtitleName(subtitle));
            if (copies.stream().anyMatch(copy -> copy.target().toString().equalsIgnoreCase(target.toString()))) {
                throw new ImportConflictException("Multiple torrent files map to the same library file");
            }
            copies.add(new PlannedCopy(source, target));
        }
        return copies;
    }

    private void copyVerified(Path completed, PlannedCopy copy, Path destination) throws IOException {
        JobFileInfo sourceInfo = copy.source();
        Path source = resolveSource(completed, sourceInfo.path());
        if (Files.isSymbolicLink(source)) {
            throw new ImportConflictException("Downloaded file is a symbolic link: " + sourceInfo.path());
        }
        if (!Files.isRegularFile(source, LinkOption.NOFOLLOW_LINKS)) {
            throw new ImportConflictException("Downloaded file is missing: " + sourceInfo.path());
        }
        long size = Files.size(source);
        if (size != sourceInfo.size()) {
            throw new ImportConflictException("Downloaded file size changed for " + sourceInfo.path());
        }
        if (size <= 0) {
            throw new ImportConflictException("Downloaded file is empty: " + sourceInfo.path());
        }

        Path temporary = destination.resolveSibling(destination.getFileName() + ".part-" + UUID.randomUUID());
        try {
            Files.copy(source, temporary, StandardCopyOption.COPY_ATTRIBUTES);
            forceToDisk(temporary);
            if (Files.size(temporary) != size) {
                throw new IOException("Staged copy has the wrong size: " + sourceInfo.path());
            }
            if (!sha256(source).equals(sha256(temporary))) {
                throw new IOException("Staged copy failed checksum verification: " + sourceInfo.path());
            }
            atomicMove(temporary, destination);
        } finally {
            Files.deleteIfExists(temporary);
        }
    }

    private void checkTarget(Path targetDirectory) {
        if (!Files.notExists(targetDirectory, LinkOption.NOFOLLOW_LINKS)) {
            throw new ImportConflictException("Library destination already exists or cannot be inspected");
        }
    }

    private void checkFreeSpace(Path movies, long required) throws IOException {
        long minimum = properties.imports().minimumFreeDiskBytes();
        long usable = Files.getFileStore(movies).getUsableSpace();
        if (usable < minimum || usable - minimum < required) {
            throw new ImportConflictException(
                    "Not enough free space in the library for a safe copy-and-verify import");
        }
    }

    private static Path resolveSource(Path completed, String relative) {
        Path path = PathSafety.resolveWithin(completed, relative);
        if (!path.startsWith(completed)) {
            throw new ImportConflictException("Download path escaped its root: " + relative);
        }
        return path;
    }

    private static Path safeTarget(Path directory, String name) {
        Path target = directory.resolve(name).normalize();
        if (!target.getParent().equals(directory)) {
            throw new ImportConflictException("Invalid library file name: " + name);
        }
        return target;
    }

    private static void atomicMove(Path source, Path target) throws IOException {
        try {
            Files.move(source, target, StandardCopyOption.ATOMIC_MOVE);
        } catch (AtomicMoveNotSupportedException e) {
            Files.move(source, target);
        }
    }

    private static void forceToDisk(Path file) throws IOException {
        try (FileChannel channel = FileChannel.open(file, java.nio.file.StandardOpenOption.WRITE)) {
            channel.force(true);
        }
    }

    private static String sha256(Path file) throws IOException {
        MessageDigest digest;
        try {
            digest = MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException e) {
            throw new IllegalStateException("SHA-256 is not available", e);
        }
        try (InputStream in = Files.newInputStream(file);
             DigestInputStream digestIn = new DigestInputStream(in, digest)) {
            byte[] buffer = new byte[1024 * 1024];
            while (digestIn.read(buffer) != -1) {
                // Consume the stream so the digest is updated.
            }
        }
        return HexFormat.of().formatHex(digest.digest());
    }

    private static void deleteQuietly(Path path) {
        if (path == null || !Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
            return;
        }
        try {
            Files.walkFileTree(path, new SimpleFileVisitor<>() {
                @Override
                public FileVisitResult visitFile(Path file, BasicFileAttributes attrs) throws IOException {
                    Files.deleteIfExists(file);
                    return FileVisitResult.CONTINUE;
                }

                @Override
                public FileVisitResult postVisitDirectory(Path dir, IOException exc) throws IOException {
                    if (exc != null) {
                        throw exc;
                    }
                    Files.deleteIfExists(dir);
                    return FileVisitResult.CONTINUE;
                }
            });
        } catch (IOException e) {
            log.warn("Could not clean staging path {}: {}", path.getFileName(), e.getMessage());
        }
    }

    private record PlannedCopy(JobFileInfo source, Path target) {
    }

    /** Keeps the importer decoupled from the media package's utility visibility. */
    private static final class MediaNamingSupport {
        private static boolean isVideo(String path) {
            return com.mediaimporter.media.MediaNaming.isVideo(path);
        }
    }
}
