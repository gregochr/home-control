package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/** A play of an item with shuffle asked on, off or not at all (docs/STEP-12.md section 5). */
class ItemShuffleTest extends ItemShuffleTestBase {

    @ParameterizedTest
    @CsvSource({
        "NORMAL, ON, SHUFFLE_NOREPEAT",
        "REPEAT_ALL, ON, SHUFFLE",
        "REPEAT_ONE, ON, SHUFFLE_REPEAT_ONE",
        "SHUFFLE_NOREPEAT, ON,",
        "SHUFFLE, ON,",
        "SHUFFLE_REPEAT_ONE, ON,",
        "NORMAL, OFF,",
        "REPEAT_ALL, OFF,",
        "REPEAT_ONE, OFF,",
        "SHUFFLE_NOREPEAT, OFF, NORMAL",
        "SHUFFLE, OFF, REPEAT_ALL",
        "SHUFFLE_REPEAT_ONE, OFF, REPEAT_ONE"})
    void theModeSetKeepsTheRepeatAndAModeThatAlreadyMatchesIsNotSet(String current, Shuffle asked, String set) {
        mode(current);

        assertThat(play(asked, 0)).isEqualTo(new CallResult.Ok<Void>(null));

        if (set == null) {
            assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, "Seek", "Play",
                "RemoveTrackRangeFromQueue");
        } else {
            assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, SET, "Seek", "Play",
                "RemoveTrackRangeFromQueue");
            assertThat(argument(SET, "NewPlayMode")).isEqualTo(set);
            assertThat(argument(SET, "InstanceID")).isEqualTo("0");
        }
    }

    @ParameterizedTest
    @ValueSource(strings = {"NORMAL", "REPEAT_ALL", "REPEAT_ONE", "SHUFFLE_NOREPEAT", "SHUFFLE",
        "SHUFFLE_REPEAT_ONE"})
    void aPlayThatSaysNothingOfShuffleNeitherReadsNorSetsTheModeAndStartsOnTheFirst(String current) {
        mode(current);

        assertThat(play(Shuffle.LEFT_ALONE, 2)).isEqualTo(new CallResult.Ok<Void>(null));

        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", "Seek", "Play",
            "RemoveTrackRangeFromQueue");
        assertThat(argument("Seek", "Target")).isEqualTo("7");
        assertThat(bounds).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"3, 0, 7", "3, 2, 9", "1, 0, 7"})
    void aShuffledPlayStartsOnTheChosenAddedTrackAndStillRemovesExactlyTheOldOnes(int count, int place,
                                                                                String target) {
        added(count);

        play(Shuffle.ON, place);

        assertThat(bounds).containsExactly(count);
        assertThat(argument("Seek", "Target")).isEqualTo(target);
        assertThat(argument("RemoveTrackRangeFromQueue", "StartingIndex")).isEqualTo("1");
        assertThat(argument("RemoveTrackRangeFromQueue", "NumberOfTracks")).isEqualTo("6");
    }

    @Test
    void withShuffleOffThePlayStartsOnTheFirstAddedTrack() {
        play(Shuffle.OFF, 2);

        assertThat(argument("Seek", "Target")).isEqualTo("7");
        assertThat(bounds).isEmpty();
    }

    /** The real chooser, through the whole client: whatever it picks is one of the added tracks. */
    @Test
    void theRunningClientSeeksOneOfTheAddedTracks() {
        Deadlines later = Deadlines.fixed(harness.later());

        harness.calls().playItem(PLAYER, playlist(Shuffle.ON), later, later);

        assertThat(argument("Seek", "Target")).isIn("7", "8", "9");
    }

    @Test
    void theRunningChooserStaysBelowItsBound() {
        assertThat(ItemPlays.RANDOM_TRACK.applyAsInt(1)).isZero();
    }

    @ParameterizedTest
    @CsvSource({"ON", "OFF"})
    void anUnknownModeSetsNothingAndIsLoggedWithoutTheItemAndTheMusicPlays(Shuffle asked) {
        mode("zz-mode");

        try (LogCapture log = new LogCapture(ItemPlays.class)) {
            assertThat(play(asked, 1)).isEqualTo(new CallResult.Ok<Void>(null));

            assertThat(log.messages()).singleElement().asString().contains("unknown play mode")
                .doesNotContain(PLAYLIST).doesNotContain("Dinner").doesNotContain("zz-mode");
        }
        assertThat(actions()).containsExactly("AddURIToQueue", "SetAVTransportURI", GET, "Seek", "Play",
            "RemoveTrackRangeFromQueue");
        assertThat(argument("Seek", "Target")).isEqualTo(asked == Shuffle.ON ? "8" : "7");
    }

    @Test
    void eachCallAsksForItsOwnDeadline() {
        List<Integer> asked = new ArrayList<>();
        Deadlines deadlines = () -> {
            asked.add(actions().size());
            return harness.later();
        };

        play(Shuffle.ON, 0, deadlines);

        assertThat(asked).containsExactly(1, 2, 3, 4, 5, 6);
    }
}
