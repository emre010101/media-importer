package com.mediaimporter.media;

import com.mediaimporter.job.Job;
import com.mediaimporter.job.JobFileInfo;
import org.springframework.stereotype.Component;

import java.util.ArrayList;
import java.util.List;

@Component
public class MediaPlanner {

    public List<MediaPlan> plan(Job job, List<JobFileInfo> files) {
        return plan(job, job.torrentName(), files);
    }

    public List<MediaPlan> plan(Job job, String torrentName, List<JobFileInfo> files) {
        String title = job.resolvedTitle() != null ? job.resolvedTitle() : job.titleHint();
        if (job.mediaType() == MediaType.TV) {
            return TvPlanner.plan(torrentName, files, title, job.resolvedYear(), job.selectedFileIndex());
        }
        return List.of(plan(torrentName, files, title, job.resolvedYear(), job.selectedFileIndex()));
    }

    public MediaPlan plan(
            String torrentName,
            List<JobFileInfo> files,
            String explicitTitle,
            Integer explicitYear,
            Integer selectedFileIndex
    ) {
        List<JobFileInfo> wantedVideos = files.stream()
                .filter(JobFileInfo::wanted)
                .filter(file -> MediaNaming.isVideo(file.path()))
                .toList();

        if (wantedVideos.isEmpty()) {
            throw new MediaPlanningException("No wanted video file was found in the torrent");
        }

        JobFileInfo selected;
        if (selectedFileIndex != null) {
            selected = files.stream()
                    .filter(file -> file.fileIndex() == selectedFileIndex)
                    .findFirst()
                    .orElseThrow(() -> new MediaPlanningException(
                            "Selected file index " + selectedFileIndex + " does not exist"));
            if (!selected.wanted()) {
                throw new MediaPlanningException("Selected file is not marked for download");
            }
            if (!MediaNaming.isVideo(selected.path())) {
                throw new MediaPlanningException("Selected file is not a supported video file");
            }
        } else if (wantedVideos.size() == 1) {
            selected = wantedVideos.getFirst();
        } else {
            throw new MediaPlanningException(
                    "Torrent contains " + wantedVideos.size()
                            + " video files; choose one with the resolve command");
        }

        TitleGuess guess = MediaNaming.guessTitle(
                torrentName, selected.path(), explicitTitle, explicitYear);
        if (guess.year() == null) {
            throw new MediaPlanningException(
                    "Could not determine the release year; provide title and year explicitly");
        }

        String libraryName = MediaNaming.safeLibraryName(
                guess.title() + " (" + guess.year() + ")");
        String videoExtension = MediaNaming.extension(selected.path());
        return new MediaPlan(guess.title(), guess.year(), libraryName, libraryName,
                videoExtension, selected.fileIndex(), subtitles(files, selected));
    }

    static List<MediaPlan.SubtitleTarget> subtitles(List<JobFileInfo> files, JobFileInfo selected) {
        String selectedBase = MediaNaming.baseName(selected.path());
        String selectedParent = MediaNaming.parent(selected.path());

        List<MediaPlan.SubtitleTarget> subtitles = new ArrayList<>();
        for (JobFileInfo file : files) {
            if (!file.wanted() || file.fileIndex() == selected.fileIndex()) {
                continue;
            }
            if (!MediaNaming.isSubtitle(file.path())) {
                continue;
            }
            if (!MediaNaming.parent(file.path()).equals(selectedParent)) {
                continue;
            }
            String suffix = MediaNaming.subtitleSuffix(file.path(), selectedBase);
            if (suffix == null) {
                continue;
            }
            subtitles.add(new MediaPlan.SubtitleTarget(
                    file.fileIndex(), suffix, MediaNaming.extension(file.path())));
        }

        return subtitles;
    }
}
