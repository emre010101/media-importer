package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

/**
 * Only the fields the dashboard needs from a single Jellyfin item.
 * Raw Jellyfin item payloads (paths, provider ids, people, stream metadata)
 * are deliberately not exposed.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinItemDetails(
        @JsonProperty("Id") String id,
        @JsonProperty("Name") String name,
        @JsonProperty("ProductionYear") Integer productionYear,
        @JsonProperty("Overview") String overview,
        @JsonProperty("Genres") List<String> genres,
        @JsonProperty("RuntimeTicks") Long runtimeTicks,
        @JsonProperty("DateCreated") String dateCreated,
        @JsonProperty("OfficialRating") String officialRating,
        @JsonProperty("CommunityRating") Double communityRating,
        @JsonProperty("IndexNumber") Integer indexNumber,
        @JsonProperty("ParentIndexNumber") Integer parentIndexNumber
) {
    public List<String> genresOrEmpty() {
        return genres == null ? List.of() : genres;
    }

    public Integer runtimeMinutes() {
        if (runtimeTicks == null) {
            return null;
        }
        // Jellyfin stores runtime in 100-nanosecond ticks.
        return (int) (runtimeTicks / 10_000_000L / 60L);
    }
}
