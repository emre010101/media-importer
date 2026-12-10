package com.mediaimporter.config;

import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.ApplicationArguments;
import org.springframework.boot.ApplicationRunner;
import org.springframework.stereotype.Component;

import java.io.IOException;
import java.nio.file.FileStore;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.UUID;

@Component
public class MediaDirectoryInitializer implements ApplicationRunner {

    private static final Logger log = LoggerFactory.getLogger(MediaDirectoryInitializer.class);

    private final AppProperties properties;

    public MediaDirectoryInitializer(AppProperties properties) {
        this.properties = properties;
    }

    @Override
    public void run(ApplicationArguments args) throws IOException {
        AppProperties.Media media = properties.media();
        Map<String, Path> directories = new LinkedHashMap<>();
        directories.put("media root", media.root());
        directories.put("incomplete downloads", media.incompleteDir());
        directories.put("completed downloads", media.completedDir());
        directories.put("movie library", media.moviesDir());
        directories.put("TV library", media.showsDir());

        for (Map.Entry<String, Path> entry : directories.entrySet()) {
            Path path = entry.getValue().toAbsolutePath().normalize();
            Files.createDirectories(path);
            if (!Files.isDirectory(path)) {
                throw new IllegalStateException(entry.getKey() + " is not a directory: " + path);
            }
            assertWritable(path, entry.getKey());
        }

        Path incomplete = media.incompleteDir().toAbsolutePath().normalize();
        Path completed = media.completedDir().toAbsolutePath().normalize();
        Path movies = media.moviesDir().toAbsolutePath().normalize();
        Path shows = media.showsDir().toAbsolutePath().normalize();

        if (incomplete.equals(completed) || completed.equals(movies) || incomplete.equals(movies)) {
            throw new IllegalStateException(
                    "Incomplete, completed and movie directories must be different paths");
        }
        if (isAncestor(completed, movies) || isAncestor(movies, completed)) {
            throw new IllegalStateException(
                    "The movie library must not contain, or be contained by, the completed downloads directory");
        }
        for (Path other : java.util.List.of(incomplete, completed, movies)) {
            Path realOther = other.toRealPath();
            Path realShows = shows.toRealPath();
            if (realShows.startsWith(realOther) || realOther.startsWith(realShows)) {
                throw new IllegalStateException("The TV library must be separate from downloads and movies");
            }
        }

        FileStore completedStore = Files.getFileStore(completed);
        FileStore moviesStore = Files.getFileStore(movies);
        if (!completedStore.equals(moviesStore)) {
            log.warn("Completed downloads and movie library are on different filesystems. "
                    + "Imports will use the slower copy-and-verify fallback.");
        }

        log.info("Media directories ready: incomplete={}, completed={}, movies={}",
                incomplete, completed, movies);
    }

    private static boolean isAncestor(Path parent, Path child) {
        return !parent.equals(child) && child.startsWith(parent);
    }

    private static void assertWritable(Path directory, String label) throws IOException {
        if (!Files.isWritable(directory)) {
            throw new IllegalStateException(label + " is not writable: " + directory);
        }
        Path probe = directory.resolve(".media-importer-write-test-" + UUID.randomUUID());
        try {
            Files.createFile(probe);
        } catch (IOException e) {
            throw new IllegalStateException(label + " is not writable: " + directory, e);
        } finally {
            Files.deleteIfExists(probe);
        }
    }
}
