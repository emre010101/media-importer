package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Only the fields the dashboard needs from a Jellyfin playback session.
 * No user names or device identifiers are exposed beyond what is needed
 * for a session count and now-playing summary.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinSession(
        @JsonProperty("Id") String id,
        @JsonProperty("Item") JellyfinSessionItem item,
        @JsonProperty("PlaySessionId") String playSessionId,
        @JsonProperty("NowPlayingItem") JellyfinSessionItem nowPlayingItem
) {
    public JellyfinSessionItem nowPlayingItemOrNull() {
        return nowPlayingItem;
    }

    @JsonIgnoreProperties(ignoreUnknown = true)
    record JellyfinSessionItem(
            @JsonProperty("Id") String id,
            @JsonProperty("Name") String name,
            @JsonProperty("ProductionYear") Integer productionYear,
            @JsonProperty("Type") String type
    ) {
    }
}
