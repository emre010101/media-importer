package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

/**
 * The small object Transmission returns from torrent_add. It is deliberately
 * separate from the full torrent_get object, whose fields are not all present
 * in an add response.
 */
@JsonIgnoreProperties(ignoreUnknown = true)
public record AddedTorrent(
        @JsonProperty("id") long id,
        @JsonProperty("hash_string") String hashString,
        @JsonProperty("name") String name
) {
    public String normalisedHash() {
        return hashString == null ? null : hashString.toLowerCase(java.util.Locale.ROOT);
    }
}
