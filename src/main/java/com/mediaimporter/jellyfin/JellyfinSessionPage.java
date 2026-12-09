package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinSessionPage(
        @JsonProperty("Items") List<JellyfinSession> items,
        @JsonProperty("TotalRecordCount") Integer totalRecordCount
) {
    public List<JellyfinSession> itemsOrEmpty() {
        return items == null ? List.of() : items;
    }
}
