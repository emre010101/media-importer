package com.mediaimporter.media;

import java.util.List;

/**
 * Everything needed to place a downloaded movie in the Jellyfin library.
 *
 * @param directoryName  Jellyfin movie folder, e.g. {@code The Matrix (1999)}
 * @param fileNameBase   Jellyfin movie file base, e.g. {@code The Matrix (1999)}
 * @param videoExtension lower-case source extension, without a dot
 * @param subtitles      matching subtitle sidecars from the same directory
 */
public record MediaPlan(
        String title,
        Integer year,
        String directoryName,
        String fileNameBase,
        String videoExtension,
        int selectedFileIndex,
        List<SubtitleTarget> subtitles
) {

    public MediaPlan {
        subtitles = List.copyOf(subtitles);
    }

    public String videoName() {
        return fileNameBase + "." + videoExtension;
    }

    public String subtitleName(SubtitleTarget subtitle) {
        return fileNameBase + subtitle.suffix() + "." + subtitle.extension();
    }

    public record SubtitleTarget(
            int fileIndex,
            String suffix,
            String extension
    ) {
    }
}
