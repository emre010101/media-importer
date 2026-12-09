package com.mediaimporter.job;

public record JobFileInfo(
        String jobId,
        int fileIndex,
        String path,
        long size,
        long bytesCompleted,
        boolean wanted,
        boolean video
) {
    public double progress() {
        if (size <= 0) {
            return bytesCompleted > 0 ? 1.0 : 0.0;
        }
        return Math.min(1.0, (double) bytesCompleted / size);
    }
}
