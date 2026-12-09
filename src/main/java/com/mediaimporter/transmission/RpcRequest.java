package com.mediaimporter.transmission;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

public record RpcRequest(
        String jsonrpc,
        long id,
        String method,
        Object params
) {
    public static RpcRequest of(long id, String method, Map<String, Object> params) {
        return new RpcRequest("2.0", id, method, params == null ? Map.of() : new LinkedHashMap<>(params));
    }

    public static RpcRequest torrentGet(long id, List<String> hashes) {
        Map<String, Object> params = new LinkedHashMap<>();
        if (hashes != null && !hashes.isEmpty()) {
            params.put("ids", hashes);
        }
        params.put("fields", TorrentFields.REQUESTED);
        return of(id, "torrent_get", params);
    }
}
