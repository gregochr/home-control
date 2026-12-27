package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.junit.jupiter.api.Test;

/** What the relay knows of a station that several favourites play (docs/STEP-12B.md section 3). */
class RelayStationSharingTest {

    private static final String ONE = "1111111111111111";
    private static final String TWO = "2222222222222222";
    private static final String OTHER = "3333333333333333";
    private static final String ONE_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8292&sn=1";
    private static final String TWO_URI = "x-sonosapi-stream:global_svc_901?sid=279&flags=8300&sn=1";
    private static final String OTHER_URI = "x-sonosapi-stream:global_svc_902?sid=279&flags=8292&sn=1";
    private static final StationAddress ADDRESS = new StationAddress("https://stream.example.com/one");

    private final AtomicLong nanos = new AtomicLong();
    private final List<FakeStation> made = new ArrayList<>();
    private final RelayDirectory directory = new RelayDirectory(nanos::get, address -> {
        FakeStation station = new FakeStation(address);
        made.add(station);
        return station;
    }, () -> Optional.of(InetAddress.getLoopbackAddress()), 8791);

    private static Catalogue.FavouriteEntry favourite(String id, String uri) {
        return new Catalogue.FavouriteEntry(ResourceKey.of("fav_" + id), id, id, "radio", true, uri, false);
    }

    private void listed(Catalogue.FavouriteEntry... favourites) {
        directory.listed(List.of(favourites));
    }

    private void both() {
        directory.switchOn();
        listed(favourite(ONE, ONE_URI), favourite(TWO, TWO_URI), favourite(OTHER, OTHER_URI));
    }

    private FakeStation learnedFrom(String id, String uri, Verdict verdict) {
        directory.judged(id, directory.learn(id, uri, ADDRESS), verdict);
        return made.getLast();
    }

    private static RelayKey key(String id, String uri) {
        return RelayKey.of(id, uri);
    }

    private void advance(Duration time) {
        nanos.addAndGet(time.toNanos());
    }

    @Test
    void aStationLearnedFromOneFavouriteIsOfferedToTheOtherAtItsOwnName() {
        both();
        FakeStation station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        assertThat(directory.offer(TWO)).hasValueSatisfying(known -> {
            assertThat(known.station()).isSameAs(station);
            assertThat(known.favouriteUri()).isEqualTo(TWO_URI);
            assertThat(known.relayUri()).endsWith("/radio/" + TWO + "-" + key(TWO, TWO_URI).version());
        });
        assertThat(directory.offer(ONE)).hasValueSatisfying(known ->
            assertThat(known.relayUri()).endsWith("/radio/" + ONE + "-" + key(ONE, ONE_URI).version()));
        assertThat(directory.served(key(TWO, TWO_URI))).containsSame(station);
        assertThat(directory.wantsLearning(TWO, TWO_URI)).isFalse();
        assertThat(directory.offer(OTHER)).isEmpty();
        assertThat(directory.served(key(OTHER, OTHER_URI))).isEmpty();
        assertThat(directory.wantsLearning(OTHER, OTHER_URI)).isTrue();
    }

    @Test
    void theRestOfTheAddressChangingKeepsWhatWasLearned() {
        both();
        FakeStation station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        String edited = "x-sonosapi-stream:global_svc_901?sid=279&flags=40";
        listed(favourite(ONE, edited));

        assertThat(directory.wantsLearning(ONE, edited)).isFalse();
        assertThat(directory.offer(ONE)).hasValueSatisfying(known -> assertThat(known.station()).isSameAs(station));
        // The address a room was given before the edit is still served.
        assertThat(directory.served(key(ONE, ONE_URI))).containsSame(station);
    }

    @Test
    void aVerdictAndTheQuietSpellsAreTheStationsForEveryFavouriteOfIt() {
        both();
        FakeStation station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudio(ONE, station);
        assertThat(directory.offer(TWO)).isEmpty();
        advance(Duration.ofMinutes(5));
        assertThat(directory.offer(TWO)).isPresent();

        // The second strike, by way of the other favourite, is twice the first.
        directory.noAudio(TWO, station);
        advance(Duration.ofMinutes(10).minusNanos(1));
        assertThat(directory.offer(ONE)).isEmpty();
        advance(Duration.ofNanos(1));
        assertThat(directory.offer(ONE)).isPresent();

        directory.unsuitable(TWO, station);

        assertThat(directory.offer(ONE)).isEmpty();
        assertThat(directory.servable(key(ONE, ONE_URI))).isFalse();
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isFalse();
    }

    @Test
    void aSpellIsKeptWhenTheStationIsLearnedAgainFromTheOtherFavourite() {
        both();
        FakeStation first = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudio(ONE, first);
        advance(Duration.ofMinutes(5));
        directory.forget(ONE, first);
        FakeStation second = learnedFrom(TWO, TWO_URI, Verdict.SUITABLE);

        directory.noAudio(TWO, second);
        advance(Duration.ofMinutes(10).minusNanos(1));

        assertThat(directory.offer(TWO)).as("the second strike doubles").isEmpty();
    }

    @Test
    void aFavouriteTakenOffTheListDoesNotTakeTheStationWithIt() {
        both();
        FakeStation station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        listed(favourite(TWO, TWO_URI));

        assertThat(directory.offer(TWO)).hasValueSatisfying(known -> assertThat(known.station()).isSameAs(station));
        assertThat(directory.served(key(ONE, ONE_URI))).containsSame(station);
        assertThat(directory.offer(ONE)).isEmpty();
    }

    @Test
    void anEditToAnotherNumberLeavesEachNameOnItsOwnStation() {
        both();
        FakeStation first = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        listed(favourite(ONE, OTHER_URI));
        assertThat(directory.wantsLearning(ONE, OTHER_URI)).isTrue();
        FakeStation second = learnedFrom(ONE, OTHER_URI, Verdict.SUITABLE);

        assertThat(directory.served(key(ONE, ONE_URI))).containsSame(first);
        assertThat(directory.served(key(ONE, OTHER_URI))).containsSame(second);
        assertThat(directory.offer(ONE)).hasValueSatisfying(known -> assertThat(known.station()).isSameAs(second));
    }

    @Test
    void theNameARoomIsOnSurvivesEightMoreVersions() {
        directory.switchOn();
        RelayKey first = key(ONE, ONE_URI);
        directory.inUse(() -> Set.of(first));
        listed(favourite(ONE, ONE_URI));
        FakeStation station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        for (int number = 1; number <= KeptVersions.MOST; number++) {
            listed(favourite(ONE, "x-sonosapi-stream:global_svc_" + number + "?sid=279"));
        }

        assertThat(directory.served(first)).containsSame(station);
    }

    @Test
    void aNameNoRoomIsOnIsForgottenAfterEightMoreVersionsAndIsThenUnknown() {
        directory.switchOn();
        listed(favourite(ONE, ONE_URI));
        learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        for (int number = 1; number <= KeptVersions.MOST; number++) {
            listed(favourite(ONE, "x-sonosapi-stream:global_svc_" + number + "?sid=279"));
        }

        RelayKey forgotten = key(ONE, ONE_URI);
        assertThat(directory.served(forgotten)).isEmpty();
        assertThat(directory.servable(forgotten)).isFalse();
        assertThat(directory.stationOf(forgotten)).isEqualTo(StationIds.of(ONE, null));
    }

    @Test
    void anIdentityIsTheNumberOfAGlobalPlayerStationElseTheFavouriteItself() {
        assertThat(StationIds.of(ONE, ONE_URI)).isEqualTo(StationIds.of(TWO, TWO_URI))
            .hasSameHashCodeAs(StationIds.of(TWO, TWO_URI)).isNotEqualTo(StationIds.of(ONE, OTHER_URI));
        assertThat(StationIds.of(ONE, "x-sonosapi-stream:s1")).isNotEqualTo(StationIds.of(TWO, "x-sonosapi-stream:s1"))
            .isEqualTo(StationIds.of(ONE, null));
        assertThat(StationIds.noteKey(ONE, ONE_URI)).isEqualTo(StationIds.noteKey(TWO, TWO_URI));
        assertThat(StationIds.noteKey(ONE, "x-sonosapi-stream:s1")).isEqualTo(key(ONE, "x-sonosapi-stream:s1"));
    }

    @Test
    void anIdentityIsEqualOnlyToAnotherOfTheSameKindAndValue() {
        StationId station = StationIds.of(ONE, ONE_URI);

        assertThat(station.equals("global_svc_901")).isFalse();
        // A favourite whose id happens to read as a station's number is not that station.
        assertThat(StationIds.of("global_svc_901", null)).isNotEqualTo(station);
        assertThat(station).hasToString("StationId[global_svc_901]");
    }

    @Test
    void whenEveryOlderVersionIsWantedNoneIsDroppedForTheNewOne() {
        KeptVersions<Integer> kept = new KeptVersions<>();
        for (int version = 0; version <= KeptVersions.MOST; version++) {
            kept.keep(new RelayKey(ONE, "v" + version), version, name -> true);
        }

        assertThat(kept.get(new RelayKey(ONE, "v0"))).contains(0);
        assertThat(kept.get(new RelayKey(ONE, "v" + KeptVersions.MOST))).contains(KeptVersions.MOST);
    }
}
