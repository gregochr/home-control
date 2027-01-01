package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicLong;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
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
        directory.judged(StationIds.of(id, uri), directory.learn(id, uri, ADDRESS), verdict);
        return made.getLast();
    }

    private static RelayKey key(String id, String uri) {
        return RelayKey.of(id, uri);
    }

    private void advance(Duration time) {
        nanos.addAndGet(time.toNanos());
    }

    @Test
    void anObjectMadeAgainForAStationIsToldItIsTheSameStation() {
        both();
        FakeStation first = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudioInTime(StationIds.of(ONE, ONE_URI), first);

        directory.learn(TWO, TWO_URI, new StationAddress("https://stream.example.com/moved"));
        directory.learn(OTHER, OTHER_URI, ADDRESS);

        assertThat(made).hasSize(3);
        assertThat(made.get(1).identity).isEqualTo(first.identity).isEqualTo(StationIds.of(ONE, ONE_URI));
        assertThat(made.get(2).identity).isNotEqualTo(first.identity);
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
        directory.noAudio(StationIds.of(ONE, ONE_URI), station);
        assertThat(directory.offer(TWO)).isEmpty();
        advance(Duration.ofMinutes(5));
        assertThat(directory.offer(TWO)).isPresent();

        // The second strike, by way of the other favourite, is twice the first.
        directory.noAudio(StationIds.of(TWO, TWO_URI), station);
        advance(Duration.ofMinutes(10).minusNanos(1));
        assertThat(directory.offer(ONE)).isEmpty();
        advance(Duration.ofNanos(1));
        assertThat(directory.offer(ONE)).isPresent();

        directory.unsuitable(StationIds.of(TWO, TWO_URI), station);

        assertThat(directory.offer(ONE)).isEmpty();
        assertThat(directory.servable(key(ONE, ONE_URI))).isFalse();
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isFalse();
    }

    @Test
    void aSpellIsKeptWhenTheStationIsLearnedAgainFromTheOtherFavourite() {
        both();
        FakeStation first = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudio(StationIds.of(ONE, ONE_URI), first);
        advance(Duration.ofMinutes(5));
        FakeStation second = learnedFrom(TWO, TWO_URI, Verdict.SUITABLE);

        directory.noAudio(StationIds.of(TWO, TWO_URI), second);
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
    void aFavouriteEditedFromAnotherServiceStopsItsOldAddressBeingServedOnceTheNewOneIsLearned() {
        String before = "x-sonosapi-stream:s1?sid=254";
        directory.switchOn();
        listed(favourite(ONE, before));
        FakeStation old = learnedFrom(ONE, before, Verdict.SUITABLE);
        listed(favourite(ONE, ONE_URI));
        assertThat(directory.served(key(ONE, before))).containsSame(old);

        learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        assertThat(directory.served(key(ONE, before))).isEmpty();
        assertThat(directory.servable(key(ONE, before))).isFalse();
    }

    @Test
    void theCopyKeptForANameARoomIsOnIsNotDroppedByEightMore() {
        RelayKey first = key(ONE, ONE_URI);
        RelayDirectory.Held copy = new RelayDirectory.Held("radio_one", new Favourite(ONE, ONE,
            FavouriteType.INSTANT_PLAY, ONE_URI, "<DIDL/>", "object.item.audioItem.audioBroadcast"));
        directory.inUse(() -> Set.of(first));
        directory.hold(first, copy);

        for (int number = 1; number <= KeptVersions.MOST; number++) {
            directory.hold(key(ONE, "x-sonosapi-stream:global_svc_" + number + "?sid=279"), copy);
        }

        assertThat(directory.copyHeld(first)).contains(copy);
    }

    @Test
    void notesAreBoundedPerStationTheOldestGoingFirst() {
        KeptVersions<Integer> kept = new KeptVersions<>();
        for (int version = 0; version <= KeptVersions.MOST; version++) {
            kept.keep(new NoteKey(ONE, "v" + version), version);
        }

        assertThat(kept.get(new NoteKey(ONE, "v0"))).isEmpty();
        assertThat(kept.get(new NoteKey(ONE, "v1"))).contains(1);
    }

    @Test
    void aStationThatFailsAgainAtTheAddressItWasLearnedAgainAtRests() {
        both();
        StationId identity = StationIds.of(ONE, ONE_URI);
        FakeStation first = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        first.listening(true);
        directory.noAudioInTime(identity, first);
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();
        directory.judged(identity, directory.learn(ONE, ONE_URI, ADDRESS), Verdict.SUITABLE);
        assertThat(directory.offer(ONE)).isPresent();

        first.listening(false);
        directory.noAudioInTime(identity, first);

        assertThat(directory.station(identity)).containsSame(first);
        assertThat(directory.offer(ONE)).isEmpty();
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isFalse();
        advance(Duration.ofMinutes(5));
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();
    }

    @Test
    void aFailureADayAfterTheLastOrAtAnotherAddressIsTheFirstAgain() {
        both();
        StationId identity = StationIds.of(ONE, ONE_URI);
        StationAddress other = new StationAddress("https://stream.example.com/two");
        directory.noAudioInTime(identity, learnedFrom(ONE, ONE_URI, Verdict.SUITABLE));

        var second = directory.learn(ONE, ONE_URI, other);
        directory.judged(identity, second, Verdict.SUITABLE);
        directory.noAudioInTime(identity, second);
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();

        advance(Duration.ofHours(24));
        directory.judged(identity, directory.learn(ONE, ONE_URI, other), Verdict.SUITABLE);
        directory.noAudioInTime(identity, second);
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();
    }

    @Test
    void oneHiccupSeenByTwoRoomsIsOneFailure() {
        both();
        StationId identity = StationIds.of(ONE, ONE_URI);
        var station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        directory.noAudioInTime(identity, station);
        directory.noAudioInTime(identity, station);

        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();
    }

    @Test
    void aRestedStationJudgedAgainIsNotLearnedOnceMore() {
        both();
        StationId identity = StationIds.of(ONE, ONE_URI);
        var station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudioInTime(identity, station);
        directory.judged(identity, directory.learn(ONE, ONE_URI, ADDRESS), Verdict.SUITABLE);
        directory.noAudioInTime(identity, station);
        advance(Duration.ofMinutes(5));
        assertThat(directory.wantsLearning(ONE, ONE_URI)).isTrue();

        directory.judged(identity, directory.learn(ONE, ONE_URI, ADDRESS), Verdict.SUITABLE);

        assertThat(directory.wantsLearning(ONE, ONE_URI)).isFalse();
        assertThat(directory.offer(ONE)).isPresent();
    }

    @Test
    void aFavouriteListedWithNoAddressTakesNoPlaceAndStopsNothingAfterIt() {
        directory.switchOn();
        List<String> versions = IntStream.range(0, KeptVersions.MOST)
            .mapToObj(number -> "x-sonosapi-stream:global_svc_" + (900 + number) + "?sid=279").toList();
        versions.forEach(uri -> directory.listed(List.of(favourite(ONE, uri))));

        directory.listed(List.of(favourite(ONE, null), favourite(TWO, ONE_URI)));

        assertThat(directory.stationOf(key(ONE, versions.getFirst())))
            .isEqualTo(StationIds.of(ONE, versions.getFirst()));
        assertThat(directory.stationOf(key(TWO, ONE_URI))).isEqualTo(StationIds.of(TWO, ONE_URI));
    }

    @Test
    void anOfferNamesTheFavouriteThatAsks() {
        both();
        learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        assertThat(directory.offer(TWO).orElseThrow().relayUri()).contains(TWO).doesNotContain(ONE);
    }

    @Test
    void whatIsLearnedNamesItsStationBeforeAnyListIsTaken() {
        directory.switchOn();
        learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);

        assertThat(directory.stationOf(key(ONE, ONE_URI))).isEqualTo(StationIds.of(ONE, ONE_URI));
    }

    @Test
    void aRestThatHasNotPassedOutlastsTheStationBeingJudgedAgain() {
        both();
        StationId identity = StationIds.of(ONE, ONE_URI);
        var station = learnedFrom(ONE, ONE_URI, Verdict.SUITABLE);
        directory.noAudioInTime(identity, station);
        directory.judged(identity, directory.learn(ONE, ONE_URI, ADDRESS), Verdict.SUITABLE);
        directory.noAudioInTime(identity, station);

        directory.judged(identity, directory.learn(ONE, ONE_URI, ADDRESS), Verdict.SUITABLE);

        assertThat(directory.offer(ONE)).isEmpty();
    }

    @Test
    void oneStationsStrikesAreNotAnothers() {
        both();
        String third = "FV:2/13";
        String uri = "x-sonosapi-stream:global_svc_902?sid=279&flags=8292&sn=1";
        directory.noAudio(StationIds.of(ONE, ONE_URI), learnedFrom(ONE, ONE_URI, Verdict.SUITABLE));
        var other = directory.learn(third, uri, new StationAddress("https://stream.example.com/two"));
        directory.judged(StationIds.of(third, uri), other, Verdict.SUITABLE);

        directory.noAudio(StationIds.of(third, uri), other);
        advance(Duration.ofMinutes(5));

        assertThat(directory.wantsLearning(third, uri)).isTrue();
    }

    @Test
    void anIdentityIsTheNumberOfAGlobalPlayerStationElseTheFavouriteItself() {
        assertThat(StationIds.of(ONE, ONE_URI)).isEqualTo(StationIds.of(TWO, TWO_URI))
            .hasSameHashCodeAs(StationIds.of(TWO, TWO_URI)).isNotEqualTo(StationIds.of(ONE, OTHER_URI));
        assertThat(StationIds.of(ONE, "x-sonosapi-stream:s1")).isNotEqualTo(StationIds.of(TWO, "x-sonosapi-stream:s1"))
            .isEqualTo(StationIds.of(ONE, null));
        assertThat(StationIds.noteKey(ONE, ONE_URI)).isEqualTo(StationIds.noteKey(TWO, TWO_URI));
        assertThat(StationIds.noteKey(ONE, "x-sonosapi-stream:s1"))
            .isEqualTo(new NoteKey(ONE, key(ONE, "x-sonosapi-stream:s1").version()));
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
