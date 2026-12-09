package com.mediaimporter.transmission;

import java.util.List;

public final class TorrentFields {

    public static final List<String> REQUESTED = List.of(
            "id",
            "hash_string",
            "name",
            "status",
            "percent_done",
            "is_finished",
            "rate_download",
            "eta",
            "total_size",
            "left_until_done",
            "download_dir",
            "error",
            "error_string",
            "metadata_percent_complete",
            "files",
            "file_stats",
            "wanted");

    private TorrentFields() {
    }
}
