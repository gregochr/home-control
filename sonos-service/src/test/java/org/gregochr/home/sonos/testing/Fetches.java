package org.gregochr.home.sonos.testing;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Fetched;

/** Reads an outside fetch's answer in the tests that are about results, not redirects. */
public final class Fetches {

    private Fetches() {
    }

    /**
     * Takes the result out of an answer that is not a redirect.
     *
     * @param fetched what a fetch came to
     * @return the result
     */
    public static ArtResult result(Fetched fetched) {
        assertThat(fetched).isInstanceOf(Fetched.Done.class);
        return ((Fetched.Done) fetched).result();
    }
}
