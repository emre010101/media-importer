package com.mediaimporter.source;

import com.mediaimporter.job.SourceType;

public record SourceInfo(
        String raw,
        SourceType type,
        String redacted,
        String torrentHash
) {
}
