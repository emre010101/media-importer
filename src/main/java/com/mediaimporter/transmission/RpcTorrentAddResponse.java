package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RpcTorrentAddResponse(
        @JsonProperty("jsonrpc") String jsonrpc,
        @JsonProperty("id") long id,
        @JsonProperty("result") TorrentAddResult result,
        @JsonProperty("error") RpcError error
) implements RpcResponse {
}
