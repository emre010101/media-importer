package com.mediaimporter.media;

import org.junit.jupiter.api.Test;

import static org.junit.jupiter.api.Assertions.assertEquals;
import static org.junit.jupiter.api.Assertions.assertNull;
import static org.junit.jupiter.api.Assertions.assertThrows;
import static org.junit.jupiter.api.Assertions.assertTrue;

class MediaNamingTest {

    @Test
    void parsesCommonReleaseNames() {
        TitleGuess guess = MediaNaming.guessTitle(
                "The.Matrix.1999.1080p.BluRay.x264-GROUP", "The.Matrix.1999.mkv", null, null);
        assertEquals("The Matrix", guess.title());
        assertEquals(1999, guess.year());
    }

    @Test
    void prefersYearInParenthesesOverTitleNumbers() {
        TitleGuess guess = MediaNaming.guessTitle(
                "Blade Runner 2049 (2017) 2160p UHD BluRay", "movie.mkv", null, null);
        assertEquals("Blade Runner 2049", guess.title());
        assertEquals(2017, guess.year());
    }

    @Test
    void usesTheLastYearWhenNoParenthesesExist() {
        TitleGuess guess = MediaNaming.guessTitle("1917 2019 1080p WEB-DL", "1917.mkv", null, null);
        assertEquals("1917", guess.title());
        assertEquals(2019, guess.year());
    }

    @Test
    void neverInventsAYear() {
        TitleGuess guess = MediaNaming.guessTitle(
                "Some.Movie.Without.A.Year.1080p.WEB-DL", "movie.mkv", null, null);
        assertEquals("Some Movie Without A Year", guess.title());
        assertNull(guess.year());
    }

    @Test
    void explicitTitleAndYearWin() {
        TitleGuess guess = MediaNaming.guessTitle(
                "wrong.name.2001.1080p", "wrong.mkv", "Correct Title", 2020);
        assertEquals("Correct Title", guess.title());
        assertEquals(2020, guess.year());
    }

    @Test
    void preservesSubtitleLanguageAndAccessibilitySuffixes() {
        assertEquals(".en",
                MediaNaming.subtitleSuffix("Movie.2020.1080p.en.srt", "Movie.2020.1080p"));
        assertEquals(".en.forced",
                MediaNaming.subtitleSuffix("Movie.2020.1080p.en.forced.srt", "Movie.2020.1080p"));
        assertEquals(".en.sdh",
                MediaNaming.subtitleSuffix("Movie.2020.1080p.en.sdh.ass", "Movie.2020.1080p"));
        assertNull(MediaNaming.subtitleSuffix("Other.Movie.en.srt", "Movie.2020.1080p"));
        assertNull(MediaNaming.subtitleSuffix("Movie.2020.1080p.../../evil.srt", "Movie.2020.1080p"));
    }

    @Test
    void rejectsUnsafeLibraryNames() {
        assertEquals("A B", MediaNaming.safeLibraryName("A/B"));
        assertThrows(IllegalArgumentException.class, () -> MediaNaming.safeLibraryName(".."));
    }

    @Test
    void recognisesVideoAndSubtitleFiles() {
        assertTrue(MediaNaming.isVideo("folder/Movie.MKV"));
        assertTrue(MediaNaming.isVideo("movie.m2ts"));
        assertTrue(MediaNaming.isSubtitle("movie.en.srt"));
        assertEquals("mkv", MediaNaming.extension("folder/Movie.MKV"));
        assertEquals("Movie", MediaNaming.baseName("folder/Movie.mkv"));
        assertEquals("folder", MediaNaming.parent("folder/Movie.mkv"));
    }
}
