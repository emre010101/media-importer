package com.mediaimporter.imports;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.nio.file.Path;

final class LibraryOwnership {
    static final String MARKER = ".media-importer-owner";

    private LibraryOwnership() {
    }

    static boolean belongsTo(Path directory, String jobId) throws IOException {
        Path marker = directory.resolve(MARKER);
        if (!Files.isRegularFile(marker, LinkOption.NOFOLLOW_LINKS)) {
            return false;
        }
        byte[] expected = jobId.getBytes(StandardCharsets.UTF_8);
        try (var input = Files.newInputStream(marker, LinkOption.NOFOLLOW_LINKS)) {
            return java.util.Arrays.equals(expected, input.readNBytes(expected.length + 1));
        }
    }
}
