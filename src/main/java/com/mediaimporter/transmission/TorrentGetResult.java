package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record TorrentGetResult(
        @JsonProperty("torrents") List<TorrentInfo> torrents,
        @JsonProperty("removed") List<Long> removed
) {
    public TorrentGetResult {
        torrents = torrents == null ? List.of() : List.copyOf(torrents);
        removed = removed == null ? List.of() : List.copyOf(removed);
    }
}
