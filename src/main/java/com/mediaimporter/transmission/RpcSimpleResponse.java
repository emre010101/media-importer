package com.mediaimporter.transmission;

import com.fasterxml.jackson.annotation.JsonIgnoreProperties;
import com.fasterxml.jackson.annotation.JsonProperty;

@JsonIgnoreProperties(ignoreUnknown = true)
public record RpcSimpleResponse(
        @JsonProperty("jsonrpc") String jsonrpc,
        @JsonProperty("id") long id,
        @JsonProperty("result") Object result,
        @JsonProperty("error") RpcError error
) implements RpcResponse {
}
