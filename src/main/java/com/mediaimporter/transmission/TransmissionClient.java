package com.mediaimporter.transmission;

import com.mediaimporter.source.TorrentPayload;

import java.time.Duration;
import java.util.List;

public interface TransmissionClient {

    SessionInfo sessionGet();

    void configureSession(String downloadDir, String incompleteDir);

    List<TorrentInfo> getTorrents(List<String> hashes);

    TorrentAddResult add(TorrentPayload payload, String downloadDir);

    void start(String hash);

    void stop(String hash);

    /**
     * Stops a torrent and waits until Transmission reports it stopped. A
     * torrent that has disappeared is treated as stopped because it can no
     * longer write to the download directory.
     */
    boolean ensureStopped(String hash, Duration timeout);

    void remove(String hash, boolean deleteLocalData);
}
