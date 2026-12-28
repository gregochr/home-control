package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class StationTitlesTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);
    private static final PlayerId THREE = FakeIds.player(3);

    private final StationTitles titles = new StationTitles();

    private static Favourite station(int number, String title) {
        return GlobalPlayer.station("global_svc_" + number, title, "/art");
    }

    private String titleFor(PlayerId player, int number) {
        return titles.titled(player, station(number, "Own")).title();
    }

    @Test
    void eachPlayerOfAGroupKeepsItsOwnAndALaterPlayerTakesTheLatest() {
        titles.loaded(List.of(ONE), station(901, "First"));
        titles.loaded(List.of(TWO), station(901, "Second"));

        assertThat(titleFor(ONE, 901)).isEqualTo("First");
        assertThat(titleFor(TWO, 901)).isEqualTo("Second");
        assertThat(titleFor(THREE, 901)).isEqualTo("Second");
        assertThat(titleFor(ONE, 902)).isEqualTo("Own");
        assertThat(titles.titled(ONE, station(901, "Own")).artUri()).isEqualTo("/art");
    }

    @Test
    void aLoadReplacesWhatThePlayerHadAndIsThenTheLatest() {
        titles.loaded(List.of(ONE, TWO), station(901, "First"));
        titles.loaded(List.of(ONE), station(901, "Again"));

        assertThat(titleFor(ONE, 901)).isEqualTo("Again");
        assertThat(titleFor(TWO, 901)).isEqualTo("First");
        assertThat(titleFor(THREE, 901)).isEqualTo("Again");
    }

    @Test
    void theOldestIsForgottenFirstAtTheBound() {
        titles.loaded(List.of(ONE), station(1, "First"));
        for (int number = 2; number <= StationTitles.MOST; number++) {
            titles.loaded(List.of(ONE), station(number, "Title " + number));
        }
        assertThat(titleFor(ONE, 1)).isEqualTo("First");

        titles.loaded(List.of(ONE), station(999, "New"));

        assertThat(titleFor(ONE, 1)).isEqualTo("Own");
        assertThat(titleFor(ONE, 2)).isEqualTo("Title 2");
    }
}
