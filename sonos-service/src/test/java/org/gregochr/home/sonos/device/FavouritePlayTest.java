package org.gregochr.home.sonos.device;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/** What a favourite's play result shows. */
class FavouritePlayTest {

    @Test
    void aPlayedResultCarriesItsUriButNeverPrintsIt() {
        FavouritePlay play = FavouritePlay.played("x-sonosapi-stream:secret");
        assertThat(play.kind()).isEqualTo(FavouritePlay.Kind.PLAYED);
        assertThat(play.uri()).isEqualTo("x-sonosapi-stream:secret");
        assertThat(play).hasToString("FavouritePlay[kind=PLAYED]");
    }
}
