package org.gregochr.home.music.provider;

import java.util.List;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.problem.CommandRejectedException;

/** Searches a provider (docs/STEP-12B.md section 4). The term is the owner's private business: never logged. */
public interface Searcher {

    /**
     * Refuses if nothing can be searched here.
     *
     * @throws CommandRejectedException {@code source-unavailable} if the provider is not set up
     */
    void requireAvailable();

    /**
     * Searches for albums or tracks.
     *
     * @param type album or track
     * @param term the words, already checked
     * @return at most 25 answers
     * @throws CommandRejectedException {@code busy} if the turn did not come in time, {@code source-unavailable} if
     *     the provider did not answer or is not set up, {@code shutting-down} once the service is stopping
     */
    List<Found> search(MusicItem.Type type, String term);
}
