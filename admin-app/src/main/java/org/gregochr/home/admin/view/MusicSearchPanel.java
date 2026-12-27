package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Objects;

/**
 * The search box and what came of it. The term is private, so {@link #toString} leaves it out.
 *
 * @param searchTerm what the box holds
 * @param typeAlbum whether albums are chosen
 * @param typeTrack whether tracks are chosen
 * @param searchHasMessage whether there is something to say instead of results
 * @param searchMessage what
 * @param searchNoResults whether the search was made and found nothing
 * @param results what was found
 */
public record MusicSearchPanel(String searchTerm, boolean typeAlbum, boolean typeTrack, boolean searchHasMessage,
        String searchMessage, boolean searchNoResults, List<MusicResultRow> results) {

    /**
     * Checks and copies the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicSearchPanel {
        Objects.requireNonNull(searchTerm, "searchTerm");
        Objects.requireNonNull(searchMessage, "searchMessage");
        results = List.copyOf(results);
    }

    @Override
    public String toString() {
        return "MusicSearchPanel[" + results.size() + " results]";
    }
}
