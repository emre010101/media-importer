package com.mediaimporter.transmission;

import com.mediaimporter.job.JobFileInfo;
import com.mediaimporter.media.MediaNaming;

import java.util.ArrayList;
import java.util.List;

public final class TorrentFileMapper {

    private TorrentFileMapper() {
    }

    public static List<JobFileInfo> toJobFiles(String jobId, TorrentInfo torrent) {
        List<JobFileInfo> files = new ArrayList<>();
        for (int i = 0; i < torrent.files().size(); i++) {
            TorrentInfo.FileEntry entry = torrent.files().get(i);
            String path = entry.name() == null ? "" : entry.name().replace('\\', '/');
            files.add(new JobFileInfo(
                    jobId,
                    i,
                    path,
                    entry.length(),
                    entry.bytesCompleted(),
                    torrent.isWanted(i),
                    MediaNaming.isVideo(path)));
        }
        return files;
    }
}
