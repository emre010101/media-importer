package com.mediaimporter.source;

/**
 * Payload handed to Transmission. Exactly one of magnet or metainfo is set.
 */
public record TorrentPayload(String magnet, String metainfoBase64, String hashHint) {

    public static TorrentPayload magnet(String magnet, String hash) {
        return new TorrentPayload(magnet, null, hash);
    }

    public static TorrentPayload metainfo(String base64) {
        return new TorrentPayload(null, base64, null);
    }
}
