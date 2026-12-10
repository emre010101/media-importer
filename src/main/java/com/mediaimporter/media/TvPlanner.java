package com.mediaimporter.media;

import com.mediaimporter.job.JobFileInfo;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.regex.Pattern;

final class TvPlanner {
    private static final Pattern EPISODE = Pattern.compile("(?i)(?<![a-z0-9])S(\\d{1,2})E(\\d{1,3})(?![a-z0-9])");
    private static final Pattern EPISODE_RANGE = Pattern.compile("(?i)^[ ._-]*(?:E\\d+|-\\d+)");
    private static final Pattern SEASON = Pattern.compile("(?i)(?<![a-z0-9])(?:S|Season[ ._-]+)\\d{1,2}.*");

    private TvPlanner() {
    }

    static List<MediaPlan> plan(String torrentName, List<JobFileInfo> files, String title, Integer year,
                                Integer selectedFileIndex) {
        List<Episode> episodes = new ArrayList<>();
        for (JobFileInfo file : files) {
            if (file.wanted() && MediaNaming.isVideo(file.path())
                    && (selectedFileIndex == null || file.fileIndex() == selectedFileIndex)) {
                episodes.add(parseEpisode(file));
            }
        }
        if (episodes.isEmpty()) {
            throw new MediaPlanningException("Choose a wanted TV video file");
        }
        episodes.sort(Comparator.comparingInt(Episode::season).thenComparingInt(Episode::number));

        var namedEpisodes = episodes.stream().filter(episode -> !episode.prefix().isBlank())
                .map(episode -> MediaNaming.guessTitle(null, episode.prefix(), null, null)).toList();
        if (namedEpisodes.stream().map(guess -> guess.title().toLowerCase(Locale.ROOT)).distinct().count() > 1
                || namedEpisodes.stream().map(TitleGuess::year).filter(java.util.Objects::nonNull).distinct().count() > 1) {
            throw new MediaPlanningException("TV files appear to belong to multiple shows. Choose one file to import");
        }

        String inferred = episodes.stream().map(Episode::prefix).filter(prefix -> !prefix.isBlank())
                .findFirst().orElse(null);
        String basis = inferred != null ? inferred : torrentName == null ? "" : SEASON.matcher(torrentName).replaceFirst("");
        if (basis.isBlank() && (title == null || title.isBlank())) {
            throw new MediaPlanningException("Provide the series title to import these TV episodes");
        }
        TitleGuess show = MediaNaming.guessTitle(null, basis.isBlank() ? title : basis, title, year);
        String showFolder = MediaNaming.safeLibraryName(
                show.year() == null ? show.title() : show.title() + " (" + show.year() + ")");
        var episodeIds = new HashSet<String>();
        List<MediaPlan> plans = new ArrayList<>();
        for (Episode episode : episodes) {
            String code = String.format(Locale.ROOT, "S%02dE%02d", episode.season(), episode.number());
            if (!episodeIds.add(code)) {
                throw new MediaPlanningException("Multiple videos match " + code + ". Choose one file to import");
            }
            String season = String.format(Locale.ROOT, "Season %02d", episode.season());
            JobFileInfo file = episode.file();
            plans.add(new MediaPlan(show.title(), show.year(), showFolder + "/" + season,
                    showFolder + " " + code, MediaNaming.extension(file.path()), file.fileIndex(),
                    MediaPlanner.subtitles(files, file)));
        }
        return List.copyOf(plans);
    }

    private static Episode parseEpisode(JobFileInfo file) {
        String name = MediaNaming.baseName(file.path());
        var match = EPISODE.matcher(name);
        if (match.find()) {
            int season = Integer.parseInt(match.group(1));
            int number = Integer.parseInt(match.group(2));
            String prefix = name.substring(0, match.start()).replaceFirst("[ ._-]+$", "");
            if (number > 0 && !EPISODE_RANGE.matcher(name.substring(match.end())).find() && !match.find()) {
                return new Episode(file, season, number, prefix);
            }
        }
        throw new MediaPlanningException("TV videos must identify one episode using S01E01-style names. "
                + "Choose a compatible file if the torrent also contains extras");
    }

    private record Episode(JobFileInfo file, int season, int number, String prefix) {
    }
}
