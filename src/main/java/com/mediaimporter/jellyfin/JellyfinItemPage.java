package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

import java.util.List;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinItemPage(
        @JsonProperty("Items") List<JellyfinItem> items,
        @JsonProperty("TotalRecordCount") Integer totalRecordCount
) {
    public List<JellyfinItem> itemsOrEmpty() {
        return items == null ? List.of() : items;
    }
}
