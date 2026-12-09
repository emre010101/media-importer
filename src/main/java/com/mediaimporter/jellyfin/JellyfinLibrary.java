package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Only the fields the dashboard needs from a Jellyfin library/drive entry.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinLibrary(
        @JsonProperty("Id") String id,
        @JsonProperty("Name") String name,
        @JsonProperty("Type") String type,
        @JsonProperty("Path") String path,
        @JsonProperty("ItemCount") Integer itemCount
) {
    public int itemCountOrZero() {
        return itemCount == null ? 0 : itemCount;
    }
}
