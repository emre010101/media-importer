package com.mediaimporter.common;

import java.io.IOException;
import java.nio.file.DirectoryStream;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;
import java.text.Normalizer;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Pattern;

public final class PathSafety {

    private static final Pattern WINDOWS_ABSOLUTE = Pattern.compile("^[A-Za-z]:.*");
    private static final Set<String> RESERVED_NAMES = Set.of(
            "con", "prn", "aux", "nul",
            "com1", "com2", "com3", "com4", "com5", "com6", "com7", "com8", "com9",
            "lpt1", "lpt2", "lpt3", "lpt4", "lpt5", "lpt6", "lpt7", "lpt8", "lpt9");

    private PathSafety() {
    }

    public static Path resolveWithin(Path root, String relative) {
        if (relative == null || relative.isBlank()) {
            throw new IllegalArgumentException("Path is empty");
        }
        if (relative.indexOf('\0') >= 0) {
            throw new IllegalArgumentException("Path contains a NUL character");
        }
        String normalizedSeparators = relative.replace('\\', '/');
        if (normalizedSeparators.startsWith("/") || WINDOWS_ABSOLUTE.matcher(normalizedSeparators).matches()) {
            throw new IllegalArgumentException("Absolute paths are not allowed: " + relative);
        }
        for (String segment : normalizedSeparators.split("/", -1)) {
            if (segment.equals("..") || segment.equals(".")) {
                throw new IllegalArgumentException("Path traversal is not allowed: " + relative);
            }
        }

        Path base = root.toAbsolutePath().normalize();
        Path resolved = base.resolve(normalizedSeparators).normalize();
        if (resolved.equals(base) || !resolved.startsWith(base)) {
            throw new IllegalArgumentException("Path escapes its configured root: " + relative);
        }
        rejectSymlinkAncestors(base, resolved);
        return resolved;
    }

    public static String safeFileName(String input) {
        if (input == null) {
            throw new IllegalArgumentException("File name is empty");
        }
        String value = Normalizer.normalize(input, Normalizer.Form.NFC);
        value = value.replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", " ");
        value = value.replaceAll("\\s+", " ").strip();
        value = value.replaceAll("^[. ]+", "").replaceAll("[. ]+$", "");
        if (value.isBlank()) {
            throw new IllegalArgumentException("File name is empty after sanitization");
        }
        String baseName = value.contains(".")
                ? value.substring(0, value.indexOf('.'))
                : value;
        if (RESERVED_NAMES.contains(baseName.toLowerCase(Locale.ROOT))) {
            value = "_" + value;
        }
        if (value.length() > 180) {
            value = value.substring(0, 180).strip();
        }
        value = value.replaceAll("[. ]+$", "").strip();
        if (value.isBlank()) {
            throw new IllegalArgumentException("File name is empty after sanitization");
        }
        return value;
    }

    public static void rejectSymlinks(Path path) throws IOException {
        if (Files.exists(path, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(path)) {
            throw new IllegalArgumentException("Symbolic links are not allowed: " + path.getFileName());
        }
    }

    public static void deleteEmptyParents(Path startDirectory, Path stopRoot) {
        Path stop = stopRoot.toAbsolutePath().normalize();
        Path current = startDirectory == null ? null : startDirectory.toAbsolutePath().normalize();
        while (current != null && current.startsWith(stop) && !current.equals(stop)) {
            if (Files.isSymbolicLink(current)) {
                return;
            }
            try (DirectoryStream<Path> entries = Files.newDirectoryStream(current)) {
                if (entries.iterator().hasNext()) {
                    return;
                }
            } catch (IOException e) {
                return;
            }
            try {
                Files.deleteIfExists(current);
            } catch (IOException e) {
                return;
            }
            current = current.getParent();
        }
    }

    public static boolean isWithin(Path root, Path candidate) {
        Path base = root.toAbsolutePath().normalize();
        Path path = candidate.toAbsolutePath().normalize();
        return path.startsWith(base) && !path.equals(base);
    }

    private static void rejectSymlinkAncestors(Path base, Path resolved) {
        Path current = base;
        if (Files.isSymbolicLink(base)) {
            throw new IllegalArgumentException("The configured root must not be a symbolic link");
        }
        for (Path segment : base.relativize(resolved)) {
            current = current.resolve(segment);
            if (Files.exists(current, LinkOption.NOFOLLOW_LINKS) && Files.isSymbolicLink(current)) {
                throw new IllegalArgumentException("Symbolic links are not allowed: " + current.getFileName());
            }
        }
    }
}
