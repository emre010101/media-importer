package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinLibraryPage(
        @JsonProperty("Items") List<JellyfinLibrary> items,
        @JsonProperty("TotalRecordCount") Integer totalRecordCount
) {
    public List<JellyfinLibrary> itemsOrEmpty() {
        return items == null ? List.of() : items;
    }
}
