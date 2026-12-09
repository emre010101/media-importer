package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * Only the fields the dashboard needs. Raw Jellyfin item payloads (paths,
 * provider ids, people, stream metadata) are deliberately not exposed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinItem(
        @JsonProperty("Id") String id,
        @JsonProperty("Name") String name,
        @JsonProperty("ProductionYear") Integer productionYear
) {
}
