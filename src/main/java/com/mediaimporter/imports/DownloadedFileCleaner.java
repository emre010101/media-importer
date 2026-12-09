package com.mediaimporter.imports;

import com.mediaimporter.common.PathSafety;
import com.mediaimporter.config.AppProperties;
import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileVisitResult;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.nio.file.SimpleFileVisitor;
import java.nio.file.attribute.BasicFileAttributes;
import java.util.List;

/**
 * Deletes downloaded data only when the user explicitly asks. Paths are always
 * constrained to the configured download roots and the roots themselves are
 * never removed.
 */
@Component
public class DownloadedFileCleaner {

    private static final Logger log = LoggerFactory.getLogger(DownloadedFileCleaner.class);

    private final AppProperties properties;

    public DownloadedFileCleaner(AppProperties properties) {
        this.properties = properties;
    }

    public void deleteDownloadedFiles(Job job, List<JobFileInfo> files) {
        Path completed = properties.media().completedDir().toAbsolutePath().normalize();
        Path incomplete = properties.media().incompleteDir().toAbsolutePath().normalize();

        for (JobFileInfo file : files) {
            for (Path root : List.of(completed, incomplete)) {
                deleteFileWithin(root, file.path());
            }
        }

        if (job.torrentName() != null && !job.torrentName().isBlank()) {
            for (Path root : List.of(completed, incomplete)) {
                deleteEntryWithin(root, job.torrentName());
            }
        }
    }

    private void deleteFileWithin(Path root, String relative) {
        try {
            Path path = PathSafety.resolveWithin(root, relative);
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (Files.isSymbolicLink(path) || !Files.isRegularFile(path, LinkOption.NOFOLLOW_LINKS)) {
                log.warn("Refusing to delete non-regular download file: {}", path.getFileName());
                return;
            }
            Files.deleteIfExists(path);
            PathSafety.deleteEmptyParents(path.getParent(), root);
        } catch (IllegalArgumentException e) {
            log.warn("Refusing to delete unsafe download path: {}", e.getMessage());
        } catch (IOException e) {
            log.warn("Could not delete download file {}: {}", relative, e.getMessage());
        }
    }

    private void deleteEntryWithin(Path root, String relative) {
        try {
            Path path = PathSafety.resolveWithin(root, relative);
            if (!Files.exists(path, LinkOption.NOFOLLOW_LINKS)) {
                return;
            }
            if (Files.isSymbolicLink(path)) {
                Files.deleteIfExists(path);
                return;
            }
            if (Files.isDirectory(path, LinkOption.NOFOLLOW_LINKS)) {
                deleteTree(path);
                PathSafety.deleteEmptyParents(path.getParent(), root);
            } else {
                Files.deleteIfExists(path);
                PathSafety.deleteEmptyParents(path.getParent(), root);
            }
        } catch (IllegalArgumentException e) {
            log.warn("Refusing to delete unsafe download path: {}", e.getMessage());
        } catch (IOException e) {
            log.warn("Could not delete download entry {}: {}", relative, e.getMessage());
        }
    }

    private static void deleteTree(Path directory) throws IOException {
        Files.walkFileTree(directory, new SimpleFileVisitor<>() {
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
    }
}
