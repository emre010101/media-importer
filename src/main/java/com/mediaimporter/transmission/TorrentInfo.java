package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.ArrayList;
import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TorrentInfo(
        @JsonProperty("id") long id,
        @JsonProperty("hash_string") String hashString,
        @JsonProperty("name") String name,
        @JsonProperty("status") int status,
        @JsonProperty("percent_done") double percentDone,
        @JsonProperty("is_finished") boolean finished,
        @JsonProperty("rate_download") long rateDownload,
        @JsonProperty("eta") long eta,
        @JsonProperty("total_size") long totalSize,
        @JsonProperty("left_until_done") long leftUntilDone,
        @JsonProperty("download_dir") String downloadDir,
        @JsonProperty("error") int error,
        @JsonProperty("error_string") String errorString,
        @JsonProperty("metadata_percent_complete") double metadataPercentComplete,
        @JsonProperty("files") List<FileEntry> files,
        @JsonProperty("file_stats") List<FileStat> fileStats,
        @JsonProperty("wanted") List<Boolean> wanted
) {

    public TorrentInfo {
        files = files == null ? List.of() : List.copyOf(files);
        fileStats = fileStats == null ? List.of() : List.copyOf(fileStats);
        wanted = wanted == null ? List.of() : List.copyOf(wanted);
    }

    public boolean metadataComplete() {
        return metadataPercentComplete >= 1.0;
    }

    /**
     * A torrent counts as complete when its metadata is known, no wanted bytes
     * remain, and Transmission either flagged it finished or reports 100%
     * progress. Transmission does not always set {@code is_finished} — for
     * example when data is moved out of the incomplete directory while the
     * torrent is still active — so relying on that flag alone can strand a
     * fully downloaded job in {@code DOWNLOADING} forever.
     */
    public boolean complete() {
        return metadataComplete()
                && leftUntilDone == 0
                && (finished || percentDone >= 1.0);
    }

    public String normalisedHash() {
        return hashString == null ? null : hashString.toLowerCase(java.util.Locale.ROOT);
    }

    public boolean isWanted(int index) {
        if (index < wanted.size()) {
            Boolean value = wanted.get(index);
            return value == null || value;
        }
        if (index < fileStats.size()) {
            return fileStats.get(index).wanted();
        }
        return true;
    }

    public List<Integer> wantedIndices() {
        List<Integer> indices = new ArrayList<>();
        for (int i = 0; i < files.size(); i++) {
            if (isWanted(i)) {
                indices.add(i);
            }
        }
        return indices;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FileEntry(
            @JsonProperty("name") String name,
            @JsonProperty("length") long length,
            @JsonProperty("bytes_completed") long bytesCompleted
    ) {
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    public record FileStat(
            @JsonProperty("wanted") boolean wanted,
            @JsonProperty("priority") long priority
    ) {
    }
}
