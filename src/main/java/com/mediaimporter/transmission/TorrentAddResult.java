package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TorrentAddResult(
        @JsonProperty("torrent_added") AddedTorrent added,
        @JsonProperty("torrent_duplicate") AddedTorrent duplicate
) {
    public boolean isDuplicate() {
        return duplicate != null;
    }

    public AddedTorrent torrent() {
        return added != null ? added : duplicate;
    }
}
