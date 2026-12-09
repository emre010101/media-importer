package com.mediaimporter.media;

import com.mediaimporter.common.PathSafety;

import java.text.Normalizer;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Heuristic identification of a movie title and year from file names, plus
 * Jellyfin-compatible file and subtitle naming. No external metadata source is
 * used and a year is never invented.
 */
public final class MediaNaming {

    private static final Pattern YEAR = Pattern.compile("(?<!\\d)(18\\d{2}|19\\d{2}|20\\d{2})(?!\\d)");
    private static final Pattern BRACKETS = Pattern.compile("[\\[\\]{}]");
    private static final Pattern RESOLUTION = Pattern.compile(
            "(?i)\\b(2160p|1080p|720p|480p|4k|uhd|hdr10\\+?|hdr|dv|dolby vision|bluray|blu-ray|brrip|bdrip|webrip"
                    + "|web-dl|webdl|hdrip|dvdrip|remux|x264|x265|h264|h265|hevc|avc|aac|ac3|dts|truehd|atmos|5\\.1|7\\.1)\\b");
    private static final Set<String> VIDEO_EXTENSIONS = Set.of(
            "mkv", "mp4", "avi", "mov", "m4v", "wmv", "flv", "ts", "m2ts", "webm", "mpg", "mpeg", "ogv");
    private static final Set<String> SUBTITLE_EXTENSIONS = Set.of("srt", "ass", "ssa", "vtt", "sub", "idx");
    private static final Pattern SAFE_SUBTITLE_SUFFIX = Pattern.compile("^[a-zA-Z0-9._-]{1,64}$");

    private MediaNaming() {
    }

    public static boolean isVideo(String path) {
        return VIDEO_EXTENSIONS.contains(extension(path));
    }

    public static boolean isSubtitle(String path) {
        return SUBTITLE_EXTENSIONS.contains(extension(path));
    }

    public static String extension(String path) {
        String name = path == null ? "" : path.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        if (dot < 0 || dot == name.length() - 1) {
            return "";
        }
        return name.substring(dot + 1).toLowerCase(Locale.ROOT);
    }

    public static String baseName(String path) {
        String name = path == null ? "" : path.replace('\\', '/');
        int slash = name.lastIndexOf('/');
        if (slash >= 0) {
            name = name.substring(slash + 1);
        }
        int dot = name.lastIndexOf('.');
        return dot > 0 ? name.substring(0, dot) : name;
    }

    public static String parent(String path) {
        String normalised = path == null ? "" : path.replace('\\', '/');
        int slash = normalised.lastIndexOf('/');
        return slash < 0 ? "" : normalised.substring(0, slash);
    }

    public static TitleGuess guessTitle(String torrentName, String videoFile, String explicitTitle, Integer explicitYear) {
        String basis = torrentName == null || torrentName.isBlank() ? videoFile : torrentName;
        if (basis == null || basis.isBlank()) {
            throw new MediaPlanningException("Cannot determine a movie title from the torrent name");
        }

        Parsed parsed = parseReleaseName(basis);

        String title;
        if (explicitTitle != null && !explicitTitle.isBlank()) {
            title = cleanTitle(explicitTitle);
        } else {
            title = cleanTitle(parsed.title());
        }
        Integer year = explicitYear != null ? explicitYear : parsed.year();

        if (year != null && (year < 1888 || year > 2100)) {
            throw new MediaPlanningException("Release year is not plausible: " + year);
        }
        if (title == null || title.isBlank()) {
            throw new MediaPlanningException("Cannot determine a movie title; provide title and year explicitly");
        }
        return new TitleGuess(title, year);
    }

    public static String safeLibraryName(String value) {
        return PathSafety.safeFileName(value);
    }

    static Parsed parseReleaseName(String raw) {
        String value = raw.replace('\\', '/');
        int slash = value.lastIndexOf('/');
        if (slash >= 0) {
            value = value.substring(slash + 1);
        }
        int dot = value.lastIndexOf('.');
        if (dot > 0) {
            String ext = value.substring(dot + 1);
            if (VIDEO_EXTENSIONS.contains(ext.toLowerCase(Locale.ROOT))
                    || SUBTITLE_EXTENSIONS.contains(ext.toLowerCase(Locale.ROOT))) {
                value = value.substring(0, dot);
            }
        }
        value = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replace('_', ' ')
                .replace('.', ' ');
        value = BRACKETS.matcher(value).replaceAll(" ");

        Matcher matcher = YEAR.matcher(value);
        List<int[]> matches = new ArrayList<>();
        while (matcher.find()) {
            matches.add(new int[]{matcher.start(), matcher.end(), Integer.parseInt(matcher.group(1))});
        }

        int chosen = -1;
        if (!matches.isEmpty()) {
            // Prefer a year in parentheses, which is the common release convention.
            for (int[] match : matches) {
                int start = match[0];
                if (start > 0 && value.charAt(start - 1) == '(') {
                    chosen = start;
                }
            }
            if (chosen < 0) {
                chosen = matches.get(matches.size() - 1)[0];
                if (chosen == 0 && matches.size() > 1) {
                    chosen = matches.get(matches.size() - 1)[0];
                }
            }
        }

        String titlePart;
        Integer year;
        if (chosen < 0) {
            titlePart = value;
            year = null;
        } else {
            int[] match = matches.get(matches.size() - 1);
            for (int[] candidate : matches) {
                if (candidate[0] == chosen) {
                    match = candidate;
                    break;
                }
            }
            titlePart = value.substring(0, match[0]);
            year = match[2];
        }

        titlePart = RESOLUTION.matcher(titlePart).replaceAll(" ");
        titlePart = titlePart.replaceAll("[()\\[\\]{}]", " ");
        titlePart = titlePart.replaceAll("[-–—]+\\s*$", " ");
        titlePart = titlePart.replaceAll("\\s+", " ").strip();
        titlePart = titlePart.replaceAll("^[\\-–—:;,. ]+|[\\-–—:;,]+$", "").strip();
        return new Parsed(titlePart, year);
    }

    private static String cleanTitle(String value) {
        String cleaned = Normalizer.normalize(value, Normalizer.Form.NFC)
                .replaceAll("[\\p{Cntrl}<>:\"/\\\\|?*]", " ")
                .replaceAll("\\s+", " ")
                .strip();
        cleaned = cleaned.replaceAll("^\\.+|\\.+$", "").strip();
        if (cleaned.length() > 150) {
            cleaned = cleaned.substring(0, 150).strip();
        }
        return cleaned;
    }

    public static String subtitleSuffix(String subtitlePath, String selectedBaseName) {
        String base = baseName(subtitlePath);
        String selected = selectedBaseName;
        if (!base.startsWith(selected)) {
            return null;
        }
        String suffix = base.substring(selected.length());
        if (suffix.isEmpty()) {
            return "";
        }
        if (!suffix.startsWith(".")) {
            return null;
        }
        suffix = suffix.substring(1);
        if (!SAFE_SUBTITLE_SUFFIX.matcher(suffix).matches()) {
            return null;
        }
        return "." + suffix;
    }

    record Parsed(String title, Integer year) {
    }
}
