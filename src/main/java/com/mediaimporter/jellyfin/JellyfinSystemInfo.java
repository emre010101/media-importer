package com.mediaimporter.jellyfin;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record JellyfinSystemInfo(
        @JsonProperty("Id") String id,
        @JsonProperty("ServerName") String serverName,
        @JsonProperty("Version") String version,
        @JsonProperty("OperatingSystem") String operatingSystem
) {
}
