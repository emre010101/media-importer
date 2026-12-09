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
import java.util.List;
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

        JobFileInfo selected = files.stream()
                .filter(file -> file.fileIndex() == plan.selectedFileIndex())
                .findFirst()
                .orElseThrow(() -> new ImportConflictException("Selected video file is no longer known"));
        if (!selected.wanted() || !MediaNamingSupport.isVideo(selected.path())) {
            throw new ImportConflictException("Selected file is not a wanted video file");
        }

        Path targetDirectory = PathSafety.resolveWithin(movies, plan.directoryName());
        Path targetVideo = safeTarget(targetDirectory, plan.videoName());
        List<PlannedCopy> copies = new ArrayList<>();
        copies.add(new PlannedCopy(selected, targetVideo));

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
                copyVerified(completed, copy, stagingDirectory);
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

    private void copyVerified(Path completed, PlannedCopy copy, Path stagingDirectory) throws IOException {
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

        Path destination = stagingDirectory.resolve(copy.target().getFileName()).normalize();
        if (!destination.getParent().equals(stagingDirectory)) {
            throw new ImportConflictException("Staged file escaped the import directory");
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
                    "Not enough free space in the movie library for a safe copy-and-verify import");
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
