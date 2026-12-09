package com.mediaimporter.api;

import com.mediaimporter.job.JobFileInfo;

public record JobFileResponse(
        int index,
        String path,
        long size,
        long bytesCompleted,
        double progress,
        boolean wanted,
        boolean video
) {
    public static JobFileResponse from(JobFileInfo file) {
        return new JobFileResponse(
                file.fileIndex(),
                file.path(),
                file.size(),
                file.bytesCompleted(),
                file.progress(),
                file.wanted(),
                file.video());
    }
}
