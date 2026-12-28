package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicLong;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.GlobalPlayer;
import org.gregochr.home.sonos.testing.Current;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.relay.StationAddress;
import org.gregochr.home.sonos.relay.Verdict;
import org.gregochr.home.sonos.testing.FakeStation;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;

/** What the relay knows about each favourite's station (docs/STEP-11.md 3.1 and 3.5). */
class RelayDirectoryTest {

    private static final String ID = "0123456789abcdef";
    private static final String URI = "x-sonosapi-stream:s1";
    private static final StationAddress ADDRESS = new StationAddress("https://stream.example.com/one");

    private final AtomicLong nanos = new AtomicLong();
    private final List<FakeStation> made = new ArrayList<>();
    private final AtomicReference<InetAddress> host = new AtomicReference<>(InetAddress.getLoopbackAddress());
    private final RelayDirectory directory = new RelayDirectory(nanos::get, address -> {
        FakeStation station = new FakeStation(address);
        made.add(station);
        return station;
    }, () -> Optional.ofNullable(host.get()), 8791);

    private void advance(Duration time) {
        nanos.addAndGet(time.toNanos());
    }

    private void learned(Verdict verdict) {
        directory.switchOn();
        directory.judged(StationIds.of(ID, null), directory.learn(ID, URI, ADDRESS), verdict);
    }

    @Test
    void aFavouriteEditedSinceItsStationWasLearnedIsOfferedOnlyAsItWasThen() {
        learned(Verdict.SUITABLE);
        directory.listed(List.of(new Catalogue.FavouriteEntry(ResourceKey.of("radio"), ID, "Radio", "radio", true,
            "x-sonosapi-stream:s2", false)));

        assertThat(directory.offer(ID)).hasValueSatisfying(known -> {
            assertThat(known.favouriteUri()).isEqualTo(URI);
            assertThat(known.relayUri()).endsWith(RelayKey.of(ID, URI).version());
        });
    }

    @Test
    void switchedOffItOffersAndWantsNothing() {
        directory.judged(StationIds.of(ID, null), directory.learn(ID, URI, ADDRESS), Verdict.SUITABLE);

        assertThat(directory.status()).isEqualTo("off");
        assertThat(directory.offer(ID)).isEmpty();
        assertThat(directory.wantsLearning(ID, URI)).isFalse();
    }

    @Test
    void aSuitableStationIsOfferedOnlyAtAnIpv4AddressThatIsKnown() throws Exception {
        learned(Verdict.SUITABLE);

        assertThat(directory.offer(ID)).hasValueSatisfying(known -> assertThat(known.relayUri())
            .isEqualTo("x-rincon-mp3radio://127.0.0.1:8791/radio/" + ID + "-" + RelayKey.of(ID, URI).version()));
        host.set(InetAddress.getByName("::1"));
        assertThat(directory.offer(ID)).isEmpty();
        host.set(null);
        assertThat(directory.offer(ID)).isEmpty();
        assertThat(directory.offer("fedcba9876543210")).isEmpty();
    }

    @ParameterizedTest
    @CsvSource({"UNSUITABLE, PT23H59M, PT2M", "PENDING, PT4M59S, PT2S"})
    void aStationThatWasNotSuitableIsNotOfferedAndIsLearnedAgainLater(Verdict verdict, Duration before,
                                                                      Duration after) {
        learned(verdict);

        assertThat(directory.offer(ID)).isEmpty();
        advance(before);
        assertThat(directory.wantsLearning(ID, URI)).isFalse();
        advance(after);
        assertThat(directory.wantsLearning(ID, URI)).isTrue();
    }

    @Test
    void anUnknownOrChangedFavouriteIsWantedAndOneBeingJudgedIsNot() {
        directory.switchOn();
        assertThat(directory.wantsLearning(ID, URI)).isTrue();

        directory.learn(ID, URI, ADDRESS);

        assertThat(directory.wantsLearning(ID, URI)).isFalse();
        assertThat(directory.wantsLearning(ID, "x-sonosapi-stream:s2")).isTrue();
    }

    @Test
    void aSuitableStationIsWantedAgainOnlyOnceAQuietSpellHasPassed() {
        learned(Verdict.SUITABLE);
        assertThat(directory.wantsLearning(ID, URI)).isFalse();

        Current.noAudio(directory, ID);
        assertThat(directory.wantsLearning(ID, URI)).isFalse();
        Current.noAudio(directory, ID);
        advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(directory.wantsLearning(ID, URI)).isTrue();
        assertThat(directory.offer(ID)).isPresent();
    }

    @Test
    void theQuietSpellsStopGrowingAtADay() {
        learned(Verdict.SUITABLE);
        for (int strike = 0; strike < 12; strike++) {
            Current.noAudio(directory, ID);
            advance(Duration.ofHours(24).plusSeconds(1));
        }
        Current.noAudio(directory, ID);

        advance(Duration.ofHours(24).minusSeconds(2));
        assertThat(directory.offer(ID)).isEmpty();
        advance(Duration.ofSeconds(3));
        assertThat(directory.offer(ID)).isPresent();
    }

    @Test
    void aVerdictForAReplacedStationIsDropped() {
        directory.switchOn();
        var old = directory.learn(ID, URI, ADDRESS);
        var current = directory.learn(ID, URI, ADDRESS);

        directory.judged(StationIds.of(ID, null), old, Verdict.SUITABLE);
        assertThat(directory.offer(ID)).isEmpty();
        directory.judged(StationIds.of(ID, null), current, Verdict.SUITABLE);

        assertThat(directory.offer(ID)).isPresent();
    }

    @Test
    void judgingUnsuitableTwiceDoesNotStartTheDayAgain() {
        learned(Verdict.SUITABLE);
        Current.unsuitable(directory, ID);
        advance(Duration.ofHours(23));
        Current.unsuitable(directory, ID);
        Current.unsuitable(directory, "fedcba9876543210");
        Current.noAudio(directory, "fedcba9876543210");
        advance(Duration.ofHours(1).plusSeconds(1));

        assertThat(directory.wantsLearning(ID, URI)).isTrue();
    }

    @Test
    void threeMissesAreNeededAndAConnectionEndsTheSpell() {
        directory.switchOn();
        assertThat(directory.missed()).isFalse();
        assertThat(directory.missed()).isFalse();
        assertThat(directory.missed()).isTrue();
        assertThat(directory.status()).isEqualTo("unreachable");
        assertThat(directory.wantsLearning(ID, URI)).isFalse();

        directory.connected();

        assertThat(directory.status()).isEqualTo("on");
        assertThat(directory.missed()).isFalse();
    }

    @Test
    void theWaitsEndExactlyWhenTheyShould() {
        learned(Verdict.PENDING);
        advance(Duration.ofMinutes(5).minusNanos(1));
        assertThat(directory.wantsLearning(ID, URI)).isFalse();
        advance(Duration.ofNanos(1));
        assertThat(directory.wantsLearning(ID, URI)).isTrue();

        learned(Verdict.UNSUITABLE);
        advance(Duration.ofHours(24).minusNanos(1));
        assertThat(directory.wantsLearning(ID, URI)).isFalse();
        advance(Duration.ofNanos(1));
        assertThat(directory.wantsLearning(ID, URI)).isTrue();
    }

    @Test
    void theRelayIsUnreachableForExactlyAnHourAndThenNeedsThreeMissesAgain() {
        directory.switchOn();
        directory.missed();
        directory.missed();
        directory.missed();

        advance(Duration.ofHours(1).minusNanos(1));
        assertThat(directory.status()).isEqualTo("unreachable");
        advance(Duration.ofNanos(1));

        assertThat(directory.status()).isEqualTo("on");
        assertThat(directory.missed()).isFalse();
        assertThat(directory.missed()).isFalse();
        assertThat(directory.missed()).isTrue();
    }

    @ParameterizedTest
    @NullSource
    @ValueSource(strings = {"x-rincon-stream:line-in", "x-rincon-queue:1", ""})
    void whatIsNotRadioOrARelayAddressIsNotTakenForOne(String uri) {
        assertThat(RelayUris.isRadio(uri)).isFalse();
        assertThat(RelayUris.favouriteId(uri)).isEmpty();
    }

    @Test
    void onlyAnIpv4HostMakesARelayAddress() throws Exception {
        assertThat(RelayUris.of(InetAddress.getByName("::1"), 8791, RelayKey.of(ID, URI))).isEmpty();
        assertThat(RelayUris.isRadio(URI)).isTrue();
        assertThat(RelayUris.keyOfPath(ID + "-fedcba9876543210")).contains(new RelayKey(ID, "fedcba9876543210"));
        assertThat(RelayUris.keyOfPath(ID)).isEmpty();
        assertThat(RelayUris.keyOfPath("nope")).isEmpty();
    }

    /** A station played by its number has a relay name of its own, with no version: the number says it all. */
    @Test
    void aStationsNumberMakesARelayNameThatIsReadBack() throws Exception {
        RelayKey key = RelayKey.of("global_svc_901", GlobalPlayer.uri("global_svc_901"));
        String named = RelayUris.of(InetAddress.getByName("127.0.0.1"), 8791, key).orElseThrow();

        assertThat(named).isEqualTo("x-rincon-mp3radio://127.0.0.1:8791/radio/global_svc_901");
        assertThat(RelayUris.key(named)).contains(key);
        assertThat(RelayUris.keyOfPath("global_svc_901")).contains(key);
        assertThat(RelayUris.isStationName(named)).isTrue();
        assertThat(RelayUris.isStationName("x-rincon-mp3radio://127.0.0.1:8791/radio/" + ID + "-" + ID)).isFalse();
    }

    @ParameterizedTest
    @ValueSource(strings = {"global_svc_", "global_svc_1234567", "global_svc_901-0123456789abcdef", "global_svc_9a"})
    void anythingElseThatLooksLikeANumberNamesNothing(String path) {
        assertThat(RelayUris.keyOfPath(path)).isEmpty();
    }

    @Test
    void anUnreachableRelayWantsNothingLearned() {
        learned(Verdict.SUITABLE);
        directory.missed();
        directory.missed();
        directory.missed();

        assertThat(directory.status()).isEqualTo("unreachable");
        assertThat(directory.wantsLearning(ID, URI + "2")).isFalse();
    }

    @Test
    void anOldStrikeForNoAudioIsForgottenAndTheWaitStartsAgainFromTheShortest() {
        learned(Verdict.SUITABLE);
        Current.noAudio(directory, ID);
        advance(Duration.ofDays(2));
        Current.noAudio(directory, ID);
        advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(directory.offer(ID)).isPresent();
    }

    @Test
    void anAddressIsServedOnlyWhileItsVersionIsTheOneKnown() {
        String edited = "x-sonosapi-stream:s2";
        RelayKey old = RelayKey.of(ID, URI);
        learned(Verdict.SUITABLE);
        assertThat(directory.served(old)).contains(made.get(0));
        assertThat(directory.servable(old)).isTrue();

        directory.judged(StationIds.of(ID, null), directory.learn(ID, edited, ADDRESS), Verdict.SUITABLE);

        assertThat(directory.served(old)).isEmpty();
        assertThat(directory.servable(old)).isFalse();
        assertThat(directory.served(RelayKey.of(ID, edited))).contains(made.get(1));
    }

    @Test
    void theSameFavouriteLearnedAtANewStationKeepsItsVersion() {
        learned(Verdict.SUITABLE);

        directory.learn(ID, URI, new StationAddress("https://stream.example.com/moved"));

        assertThat(directory.served(RelayKey.of(ID, URI))).contains(made.get(1));
    }

    @Test
    void theCopiesOfTheVersionsTakenLastAreKept() {
        for (int version = 0; version < KeptVersions.MOST; version++) {
            directory.hold(RelayKey.of(ID, URI + version), copy());
        }
        // Taken again, the first is the newest; one more then drops the second.
        directory.hold(RelayKey.of(ID, URI + 0), copy());
        directory.hold(RelayKey.of(ID, URI + KeptVersions.MOST), copy());

        assertThat(directory.copyHeld(RelayKey.of(ID, URI + 0))).isPresent();
        assertThat(directory.copyHeld(RelayKey.of(ID, URI + 1))).isEmpty();
        assertThat(directory.copyHeld(RelayKey.of(ID, URI + 2))).isPresent();
        assertThat(directory.copyHeld(RelayKey.of("fedcba9876543210", URI))).isEmpty();
    }

    @Test
    void aKeyShowsNeitherTheFavouriteNorTheVersion() {
        assertThat(RelayKey.of(ID, URI)).hasToString("RelayKey[redacted]");
    }

    private static RelayDirectory.Held copy() {
        return new RelayDirectory.Held("alias", null);
    }

    @Test
    void whatIsSaidOfAStationThatHasBeenReplacedChangesNothing() {
        learned(Verdict.SUITABLE);
        RelayStation old = made.get(0);
        directory.judged(StationIds.of(ID, null), directory.learn(ID, URI + "2", ADDRESS), Verdict.SUITABLE);

        directory.noAudio(StationIds.of(ID, null), old);
        directory.unsuitable(StationIds.of(ID, null), old);
        directory.stale(StationIds.of(ID, null), old);

        assertThat(directory.offer(ID)).isPresent();
    }

    @Test
    void anEditedFavouriteStartsWithTheShortestWait() {
        learned(Verdict.SUITABLE);
        directory.noAudio(StationIds.of(ID, null), made.get(0));
        advance(Duration.ofMinutes(5).plusSeconds(1));
        directory.judged(StationIds.of(ID, null), directory.learn(ID, URI + "2", ADDRESS), Verdict.SUITABLE);
        directory.noAudio(StationIds.of(ID, null), made.get(1));

        advance(Duration.ofMinutes(5).plusSeconds(1));

        assertThat(directory.offer(ID)).isPresent();
    }
}
