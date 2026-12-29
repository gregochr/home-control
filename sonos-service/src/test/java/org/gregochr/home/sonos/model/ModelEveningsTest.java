package org.gregochr.home.sonos.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;
import org.junit.jupiter.api.Test;

/** The model's own evenings: ones that once matched by a number or a shortcut the text does not have. */
class ModelEveningsTest {

    private static Step at(int second, What what, String arg) {
        return new Step(second, 1, what, arg, false, Anchor.AT_SECOND);
    }

    private static EveningPlayer.Outcome play(Address address, State state, int end, Step... steps) {
        Evening evening = new Evening("own", "own", List.of(new Evening.Start(1, address, state, 1)), List.of(steps),
            end, Map.of(1, Sound.SILENT), Evening.ANY);
        return EveningPlayer.play(evening, false);
    }

    /**
     * Version 3, section 2: after GAVE_UP there is no open debt, so a plain play on the station's own address makes
     * none. The speaker's own play cannot open and nothing is owed.
     */
    @Test
    void aPlayAfterTheTriesAreUsedUpOwesNothing() {
        EveningPlayer.Outcome outcome = play(Address.ALBUM, State.STOPPED, 900,
            at(10, What.STATION_SLOW, "999"), at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED"),
            at(605, What.DECK_PLAY, "REACHES"), at(620, What.STATION_OPENS, ""));

        assertThat(outcome.heard()).containsEntry(1, Sound.SILENT);
    }

    /** Version 3, section 6: a LEAVE ends the debt; the chosen album ending by itself does not wake it. */
    @Test
    void anAlbumChosenOverAnOwedRoomEndsAndStaysSilent() {
        for (int[] when : new int[][] {{20, 25}, {100, 200}}) {
            EveningPlayer.Outcome outcome = play(Address.ALBUM, State.STOPPED, 500,
                at(10, What.STATION_SLOW, "999"), at(10, What.PLAY_FAVOURITE, "RADIO ANSWERED"),
                at(when[0], What.APP_PLAY, "ALBUM"), at(when[1], What.GIVES_UP, ""), at(300, What.STATION_OPENS, ""));

            assertThat(outcome.heard()).containsEntry(1, Sound.SILENT);
        }
    }

    /**
     * Version 3, section 3: once a restore is answered the exceptions that hang on the cause end, so a stop reported a
     * second after it is a person's.
     */
    @Test
    void aStopAfterAnAnsweredRestoreOfAStuckListenerIsAPersons() {
        EveningPlayer.Outcome outcome = play(Address.RADIO_RELAY, State.PLAYING, 120,
            at(10, What.LISTENER_LOST, "WRITE_STUCK"), at(11, What.GIVES_UP, ""));

        assertThat(outcome.heard()).containsEntry(1, Sound.SILENT);
        assertThat(outcome.restores()).isEqualTo(1);
    }
}
