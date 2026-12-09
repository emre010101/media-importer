package com.mediaimporter.imports;

public record ImportResult(
        String libraryPath,
        String targetDirectory,
        long bytesImported
) {
}
