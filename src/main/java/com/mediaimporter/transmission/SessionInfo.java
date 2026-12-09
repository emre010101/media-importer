package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record SessionInfo(
        @JsonProperty("version") String version,
        @JsonProperty("rpc_version_semver") String rpcVersionSemver,
        @JsonProperty("download_dir") String downloadDir,
        @JsonProperty("incomplete_dir") String incompleteDir,
        @JsonProperty("incomplete_dir_enabled") Boolean incompleteDirEnabled,
        @JsonProperty("rename_partial_files") Boolean renamePartialFiles,
        @JsonProperty("start_added_torrents") Boolean startAddedTorrents
) {
}
