package com.mediaimporter.jellyfin;

import java.util.List;

/**
 * Narrow, read-mostly view of the Jellyfin API used by this application.
 * Keeping it an interface makes the integration replaceable in tests and
 * keeps the rest of the importer free of Jellyfin wire details.
 */
public interface JellyfinClient {

    JellyfinSystemInfo systemInfo();

    void refreshLibrary();

    List<JellyfinItem> findMovies(String searchTerm, int limit);

    JellyfinImage primaryImage(String itemId, int maxWidth);

    List<JellyfinLibrary> listLibraries();

    JellyfinItemDetails getItem(String itemId);

    List<JellyfinSession> listSessions();
}
