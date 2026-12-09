package com.mediaimporter.common;

import org.junit.jupiter.api.Test;

import java.nio.file.Path;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class PathSafetyTest {

    private final Path root = Path.of("/media/downloads/completed");

    @Test
    void resolvesRelativePathsInsideTheRoot() {
        Path path = PathSafety.resolveWithin(root, "Movie (2020)/Movie.mkv");
        assertTrue(path.startsWith(root.normalize()));
        assertEquals("Movie.mkv", path.getFileName().toString());
    }

    @Test
    void rejectsTraversalAndAbsolutePaths() {
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "../movies/Movie.mkv"));
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "Movie/../../etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "/etc/passwd"));
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "C:\\Windows\\system.ini"));
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "Movie\0.mkv"));
    }

    @Test
    void rejectsBackslashTraversal() {
        assertThrows(IllegalArgumentException.class,
                () -> PathSafety.resolveWithin(root, "..\\movies\\Movie.mkv"));
    }

    @Test
    void checksContainment() {
        assertTrue(PathSafety.isWithin(root, root.resolve("Movie/movie.mkv")));
        assertFalse(PathSafety.isWithin(root, root));
        assertFalse(PathSafety.isWithin(root, Path.of("/media/movies")));
    }

    @Test
    void sanitisesFileNames() {
        assertEquals("A B", PathSafety.safeFileName("A:B"));
        assertEquals("movie", PathSafety.safeFileName("..movie.."));
        assertThrows(IllegalArgumentException.class, () -> PathSafety.safeFileName("...."));
        assertEquals("_con", PathSafety.safeFileName("con"));

        String truncated = PathSafety.safeFileName("a".repeat(179) + ".b");
        assertEquals(179, truncated.length());
        assertFalse(truncated.endsWith("."));
    }
}
