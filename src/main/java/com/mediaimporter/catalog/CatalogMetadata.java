package com.mediaimporter.catalog;

import com.mediaimporter.media.MediaType;

import java.util.List;

public record CatalogMetadata(
        MediaType mediaType, String title, Integer year, Integer tmdbId, String imdbId,
        String overview, List<String> genres, List<Integer> genreIds, Integer runtimeMinutes,
        String posterRef, String trailerKey, Rating tmdbRating, Rating imdbRating
) {
    public record Rating(double value, Long votes, String source) {
    }

    public CatalogMetadata withImdb(String id, Rating rating) {
        return new CatalogMetadata(mediaType, title, year, tmdbId, id, overview, genres, genreIds,
                runtimeMinutes, posterRef, trailerKey, tmdbRating, rating);
    }
}
