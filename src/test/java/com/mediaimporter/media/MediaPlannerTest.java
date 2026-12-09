package com.mediaimporter.media;

import com.mediaimporter.job.JobFileInfo;
import org.junit.jupiter.api.Test;

import java.util.List;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertThrows;

class MediaPlannerTest {

    private final MediaPlanner planner = new MediaPlanner();

    @Test
    void plansAJellyfinMovieWithSubtitles() {
        List<JobFileInfo> files = List.of(
                file(0, "The.Matrix.1999.1080p/Movie.mkv", 10_000, true),
                file(1, "The.Matrix.1999.1080p/Movie.en.srt", 1_000, true),
                file(2, "The.Matrix.1999.1080p/Movie.en.forced.srt", 500, true),
                file(3, "The.Matrix.1999.1080p/sample.mkv", 100, false));

        MediaPlan plan = planner.plan("The.Matrix.1999.1080p", files, null, null, null);

        assertEquals("The Matrix", plan.title());
        assertEquals(1999, plan.year());
        assertEquals("The Matrix (1999)", plan.directoryName());
        assertEquals("The Matrix (1999)", plan.fileNameBase());
        assertEquals("mkv", plan.videoExtension());
        assertEquals(0, plan.selectedFileIndex());
        assertEquals(2, plan.subtitles().size());
        assertEquals(".en", plan.subtitles().get(0).suffix());
        assertEquals(".en.forced", plan.subtitles().get(1).suffix());
    }

    @Test
    void usesAnExplicitFileSelection() {
        List<JobFileInfo> files = List.of(
                file(0, "Movie.2020/a.mkv", 100, true),
                file(1, "Movie.2020/b.mkv", 200, true));

        MediaPlan plan = planner.plan("Movie.2020", files, null, null, 1);
        assertEquals(1, plan.selectedFileIndex());
    }

    @Test
    void refusesAmbiguousMultipleVideos() {
        List<JobFileInfo> files = List.of(
                file(0, "Movie.2020/a.mkv", 100, true),
                file(1, "Movie.2020/b.mkv", 200, true));

        MediaPlanningException error = assertThrows(MediaPlanningException.class,
                () -> planner.plan("Movie.2020", files, null, null, null));
        assertEquals(true, error.getMessage().contains("choose one"));
    }

    @Test
    void refusesWhenNoYearCanBeDetermined() {
        List<JobFileInfo> files = List.of(file(0, "Some.Movie/movie.mkv", 100, true));
        assertThrows(MediaPlanningException.class,
                () -> planner.plan("Some.Movie", files, null, null, null));
    }

    private static JobFileInfo file(int index, String path, long size, boolean wanted) {
        return new JobFileInfo("job", index, path, size, size, wanted, MediaNaming.isVideo(path));
    }
}
