package org.gregochr.home.music.api;

import java.util.List;

import org.gregochr.home.music.library.ItemBody;
import org.gregochr.home.music.provider.Found;

/**
 * The body of {@code GET /v1/search}.
 *
 * @param results the answers, at most 25
 */
public record SearchBody(List<Result> results) {

    /** Copies the list. */
    public SearchBody {
        results = List.copyOf(results);
    }

    static SearchBody of(List<Found> found) {
        return new SearchBody(found.stream()
            .map(one -> new Result(ItemBody.of(one.item()), one.name(), one.artist())).toList());
    }

    /**
     * One answer.
     *
     * @param item what it plays, to be copied into a play or into the list
     * @param name its name, or null for a share link
     * @param artist the artist, or null
     */
    public record Result(ItemBody item, String name, String artist) {

        @Override
        public String toString() {
            return "Result[" + item + "]";
        }
    }
}
