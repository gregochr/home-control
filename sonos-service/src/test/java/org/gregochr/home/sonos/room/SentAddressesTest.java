package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.HashSet;
import java.util.Set;
import java.util.stream.IntStream;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** The record of what was sent only grows, up to its cap, and then forgets the oldest that nothing is loaded with. */
class SentAddressesTest {

    private final Set<String> loaded = new HashSet<>();
    private final SentAddresses sent = new SentAddresses(() -> loaded);

    /** A relay address stands for a favourite's own, so both are loaded: neither is forgotten, both are shown. */
    @Test
    void aPlayerOnARelayAddressIsLoadedWithTheFavouritesOwnToo() {
        HeardPlayers players = new HeardPlayers(uri -> "x-test:relay".equals(uri) ? "x-test:own" : uri);

        players.reported(FakeIds.player(1), new PlayerReport(null, "x-test:relay", SourceKind.RADIO, null, null, null,
            TrackState.ABSENT, null, null, null));

        assertThat(players.loads(MediaUris.key("x-test:own"))).isTrue();
        assertThat(players.loads(MediaUris.key("x-test:relay"))).isTrue();
        assertThat(players.loads(MediaUris.key("x-test:other"))).isFalse();
    }

    @Test
    void nothingIsSaidOfAnAddressNeverSentOrFound() {
        assertThat(sent.titled("a")).isFalse();
        assertThat(sent.wasFound("a")).isFalse();
        assertThat(sent.onlyTitled("a", null)).isFalse();
    }

    @Test
    void anAddressWithoutAKeyIsNothingToRecord() {
        sent.sent(MediaUris.key(" "), "one");

        assertThat(sent.titled(null)).isFalse();
        assertThat(sent.onlyTitled(null, "one")).isFalse();
    }

    @Test
    void aSecondTitleIsNeverForgottenHoweverManyFollow() {
        sent.sent("a", "one");
        sent.sent("a", "one");
        assertThat(sent.onlyTitled("a", "one")).isTrue();

        sent.sent("a", null);
        sent.sent("a", "one");

        assertThat(sent.titled("a")).isTrue();
        assertThat(sent.onlyTitled("a", "one")).isFalse();
        assertThat(sent.onlyTitled("a", null)).isFalse();
    }

    @Test
    void aFindingAloneIsNoSend() {
        sent.found("a");

        assertThat(sent.wasFound("a")).isTrue();
        assertThat(sent.titled("a")).isFalse();
        assertThat(sent.onlyTitled("a", null)).isFalse();
        sent.sent("b", "one");
        assertThat(sent.wasFound("b")).as("a send is no finding").isFalse();
    }

    @Test
    void beyondTheCapTheOldestThatNothingIsLoadedWithIsForgotten() {
        loaded.add("key0");
        IntStream.range(0, SentAddresses.CAP).forEach(number -> sent.sent("key" + number, "title"));

        sent.sent("key5", "title");
        assertThat(sent.titled("key1")).as("one already held drops none").isTrue();
        sent.sent("one more", "title");

        assertThat(sent.titled("key0")).as("loaded").isTrue();
        assertThat(sent.titled("key1")).as("the oldest of the rest").isFalse();
        assertThat(sent.titled("key2")).isTrue();
        assertThat(sent.titled("one more")).isTrue();
    }

    /** One being sent again is not the oldest: it may be about to be loaded. */
    @Test
    void anAddressNotedAgainIsTheLastToBeForgotten() {
        IntStream.range(0, SentAddresses.CAP).forEach(number -> sent.sent("key" + number, "title"));

        sent.sent("key0", "title");
        sent.sent("one more", "title");

        assertThat(sent.titled("key0")).isTrue();
        assertThat(sent.titled("key1")).isFalse();
    }

    @Test
    void whenEveryOneIsLoadedNoneIsForgotten() {
        IntStream.range(0, SentAddresses.CAP).forEach(number -> {
            loaded.add("key" + number);
            sent.found("key" + number);
        });

        sent.found("one more");

        assertThat(sent.wasFound("key0")).isTrue();
        assertThat(sent.wasFound("one more")).isTrue();
    }

    @Test
    void anAddressFoundBeforeItWasSentStaysFound() {
        sent.found("a");
        sent.sent("a", "one");

        sent.found("a");

        assertThat(sent.wasFound("a")).isTrue();
    }

    @Test
    void anAddressSentUnderOneTitleIsNotOnlyUnderAnother() {
        sent.sent("a", "one");

        assertThat(sent.onlyTitled("a", "two")).isFalse();
        assertThat(sent.onlyTitled("a", null)).isFalse();
    }
}
