package com.mediaimporter.transmission;

import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertFalse;
import static org.junit.jupiter.api.Assertions.assertTrue;

class TorrentInfoTest {

    private static final String HASH = "8eaca075d467a373b871dff7b9b694ea532b6a43";

    @Test
    void finishedTorrentWithAllBytesIsComplete() {
        assertTrue(torrent(true, 1.0, 0, 1.0).complete());
    }

    /**
     * Regression: Transmission can report a fully downloaded torrent without
     * setting {@code is_finished} (for example when data is moved out of the
     * incomplete directory while the torrent is still active). Such a job used
     * to stay in {@code DOWNLOADING} forever.
     */
    @Test
    void fullyDownloadedTorrentWithoutFinishedFlagIsStillComplete() {
        assertTrue(torrent(false, 1.0, 0, 1.0).complete());
    }

    @Test
    void torrentWithRemainingBytesIsNotComplete() {
        assertFalse(torrent(true, 0.99, 1024, 1.0).complete());
    }

    @Test
    void magnetWithoutMetadataIsNotComplete() {
        assertFalse(torrent(false, 0.0, 0, 0.0).complete());
    }

    @Test
    void incompleteMetadataWinsOverProgress() {
        assertFalse(torrent(true, 1.0, 0, 0.5).complete());
    }

    private static TorrentInfo torrent(
            boolean finished, double percentDone, long leftUntilDone, double metadataPercent) {
        return new TorrentInfo(
                1,
                HASH,
                "Movie",
                4,
                percentDone,
                finished,
                0,
                0,
                100,
                leftUntilDone,
                "/media/downloads/completed",
                0,
                "",
                metadataPercent,
                List.of(),
                List.of(),
                List.of());
    }
}
