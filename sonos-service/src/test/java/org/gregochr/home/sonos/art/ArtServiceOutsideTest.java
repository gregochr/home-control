package org.gregochr.home.sonos.art;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.function.IntSupplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.OutsideArtSource;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** The art service for outside art (ADR-0032): where it is asked of, when it is none, and each row of the outcomes. */
class ArtServiceOutsideTest {

    private static final String HOST = "art.example.com";
    private static final String URL = "https://art.example.com/a.png?x=%2F";
    private static final String PATH = "/a.png?x=%2F";
    private static final Duration NO_ART_TTL = Duration.ofSeconds(60);
    private static final Duration TIMEOUT_TTL = Duration.ofSeconds(10);

    private ArtRig rig;

    @BeforeEach
    void start() {
        rig = new ArtRig(ArtRig.limits(), Topologies.of(1, 1, 2, 3, 4, 5));
    }

    private static Problem problem(ArtOutcome outcome) {
        assertThat(outcome).isInstanceOf(ArtOutcome.Failed.class);
        return ((ArtOutcome.Failed) outcome).problem();
    }

    private static ArtRules listed(String... hosts) {
        return new ArtRules(OutsideMode.LISTED, Stream.of(hosts).map(OutsideHost::new).collect(Collectors.toSet()));
    }

    @Test
    void aFavouritesOutsideArtIsFetchedFromItsHostAndNoSpeakerIsAsked() {
        String key = rig.favourite("Radio", URL);
        rig.outside.of(HOST, ArtRig.PNG);

        ArtOutcome outcome = rig.art.favourite(key, ArtRig.ANY);

        assertThat(outcome).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.outside.paths()).containsExactly(PATH);
        assertThat(rig.sonos.art().paths()).isEmpty();
    }

    @Test
    void aRoomsOutsideArtIsServedWithTheRoomsIdAsItsTag() {
        rig.plays(1, URL);
        rig.outside.of(HOST, ArtRig.JPEG);

        ArtOutcome outcome = rig.room(1);

        assertThat(outcome).isEqualTo(new ArtOutcome.Served(ArtRig.JPEG.type(), ArtRig.JPEG.bytes(), rig.idOf(1)));
        assertThat(rig.sonos.art().fetches(1)).isZero();
    }

    @Test
    void twoRoomsPlayingTheSameOutsideArtShareOneFetch() {
        rig.plays(1, URL);
        rig.plays(2, URL);
        rig.outside.of(HOST, ArtRig.PNG);

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(rig.room(2)).isInstanceOf(ArtOutcome.Served.class);

        assertThat(rig.outside.fetches(HOST)).isEqualTo(1);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(1);
    }

    @Test
    void aRoomWhoseCoordinatorIsOfflineStillGetsItsOutsideArt() {
        rig.plays(1, URL);
        rig.outside.of(HOST, ArtRig.PNG);
        rig.sonos.statusOf(1, false, false);

        assertThat(rig.room(1)).isInstanceOf(ArtOutcome.Served.class);
    }

    @Test
    void aFavouriteGetsItsOutsideArtWhenNoSpeakerIsOnline() {
        String key = rig.favourite("Radio", URL);
        rig.outside.of(HOST, ArtRig.PNG);
        for (int player = 1; player <= 5; player++) {
            rig.sonos.statusOf(player, false, false);
        }

        assertThat(rig.art.favourite(key, ArtRig.ANY)).isInstanceOf(ArtOutcome.Served.class);
    }

    @Test
    void aSpeakerPathStillNeedsItsSpeakerOnlineWhileOutsideArtDoesNot() {
        rig.plays(1, "/getaa?s=1");
        rig.sonos.statusOf(1, false, false);

        assertThat(problem(rig.room(1)).type()).isEqualTo(ProblemType.DEVICE_OFFLINE);
    }

    @Test
    void aMatchingTagIsNotModifiedWithoutALookup() {
        rig.plays(1, URL);
        String id = rig.idOf(1);

        ArtOutcome outcome = rig.art.room("room_1", new ArtRequest("\"" + id + "\"", mediaType -> true));

        assertThat(outcome).isEqualTo(new ArtOutcome.NotModified(id));
        assertThat(rig.outside.lookups(HOST)).isZero();
    }

    @Test
    void withOutsideArtOffTheStateHasNoIdAndTheEndpointsSayNoArtWithoutALookup() {
        ArtRig off = new ArtRig(ArtRig.limits(), Topologies.of(1, 1, 2), new ArtRules(OutsideMode.OFF, Set.of()));
        off.plays(1, URL);
        String key = off.favourite("Radio", URL);

        assertThat(off.idOf(1)).isNull();
        assertThat(off.states.catalogue().favourites().getFirst().art()).isNull();
        assertThat(problem(off.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(problem(off.art.favourite(key, ArtRig.ANY)).extensions()).containsEntry("reason", "no-art");
        assertThat(off.outside.lookups(HOST)).isZero();
    }

    @Test
    void inListedModeOnlyTheNamedHostsHaveAnIdAndAnArt() {
        ArtRig only = new ArtRig(ArtRig.limits(), Topologies.of(1, 1, 2), listed("other.example.com"));
        only.plays(1, URL);
        only.plays(2, "https://other.example.com/b.png");
        only.outside.of("other.example.com", ArtRig.PNG);

        assertThat(only.idOf(1)).isNull();
        assertThat(problem(only.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(only.idOf(2)).isNotNull();
        assertThat(only.room(2)).isInstanceOf(ArtOutcome.Served.class);
        assertThat(only.outside.lookups(HOST)).isZero();
    }

    @Test
    void anEmptyListInListedModeMeansNoOutsideArt() {
        ArtRig none = new ArtRig(ArtRig.limits(), Topologies.of(1, 1), listed());
        none.plays(1, URL);

        assertThat(none.idOf(1)).isNull();
    }

    @Test
    void anIdIssuedBeforeTheSettingChangedAnswersNoArtAndNothingIsFetched() {
        ArtRig changed = new ArtRig(ArtRig.limits(), Topologies.of(1, 1), ArtRules.defaults(),
            new ArtRules(OutsideMode.OFF, Set.of()));
        changed.plays(1, URL);

        assertThat(changed.idOf(1)).isNotNull();
        assertThat(problem(changed.room(1)).extensions()).containsEntry("reason", "no-art");
        assertThat(changed.outside.lookups(HOST)).isZero();
    }

    /** The answer is kept for the TTL to the nanosecond: one call before it, a new one at it. */
    private void keptFor(Duration ttl, IntSupplier calls) {
        assertThat(calls.getAsInt()).isEqualTo(1);
        rig.room(1);
        assertThat(calls.getAsInt()).isEqualTo(1);

        rig.ticker.advance(ttl.minusNanos(1));
        rig.room(1);
        assertThat(calls.getAsInt()).as("still kept one nanosecond before the TTL").isEqualTo(1);

        rig.ticker.advance(Duration.ofNanos(1));
        rig.room(1);
        assertThat(calls.getAsInt()).as("asked again at the TTL").isEqualTo(2);
    }

    @Test
    void noArtFromTheHostIs404KeptSixtySecondsAndThenAskedAgain() {
        rig.plays(1, URL);
        rig.outside.of(HOST, new ArtResult.NotFound());

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");

        keptFor(NO_ART_TTL, () -> rig.outside.fetches(HOST));
    }

    @Test
    void aRefusedAnswerIsNoArtKeptSixtySeconds() {
        rig.plays(1, URL);
        rig.outside.of(HOST, new ArtResult.Refused(ArtRefusal.BAD_RESPONSE));

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");

        keptFor(NO_ART_TTL, () -> rig.outside.fetches(HOST));
    }

    @Test
    void aRefusedAddressIsNoArtKeptSixtySecondsAndTheHostIsNotFetchedFrom() {
        rig.plays(1, URL);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.Refused(ArtRefusal.ADDRESS)));

        assertThat(problem(rig.room(1)).extensions()).containsEntry("reason", "no-art");

        keptFor(NO_ART_TTL, () -> rig.outside.lookups(HOST));
        assertThat(rig.outside.fetches(HOST)).isZero();
    }

    @Test
    void aHostErrorIs502DeviceErrorKeptTenSeconds() {
        rig.plays(1, URL);
        rig.outside.of(HOST, new ArtResult.SpeakerError());

        Problem first = problem(rig.room(1));
        assertThat(first.type()).isEqualTo(ProblemType.DEVICE_ERROR);
        assertThat(first.detail()).doesNotContain("speaker").contains("art source");

        keptFor(TIMEOUT_TTL, () -> rig.outside.fetches(HOST));
    }

    @Test
    void aTimeoutIs504DeviceTimeoutKeptTenSeconds() {
        rig.plays(1, URL);
        rig.outside.of(HOST, new ArtResult.TimedOut());

        Problem first = problem(rig.room(1));
        assertThat(first.type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);
        assertThat(first.detail()).doesNotContain("speaker").contains("art source");

        keptFor(TIMEOUT_TTL, () -> rig.outside.fetches(HOST));
    }

    @Test
    void aLookupTimeoutIs504AndKeptTenSeconds() {
        rig.plays(1, URL);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.TimedOut()));

        assertThat(problem(rig.room(1)).type()).isEqualTo(ProblemType.DEVICE_TIMEOUT);

        keptFor(TIMEOUT_TTL, () -> rig.outside.lookups(HOST));
        assertThat(rig.outside.fetches(HOST)).isZero();
    }


    @Test
    void aFullLookupPoolIs503BusyAndNeverKept() {
        rig.plays(1, URL);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.Busy()));

        assertThat(problem(rig.room(1)).type()).isEqualTo(ProblemType.BUSY);
        assertThat(problem(rig.room(1)).type()).isEqualTo(ProblemType.BUSY);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);
        assertThat(rig.outside.fetches(HOST)).isZero();
    }

    @Test
    void anInterruptedLookupIsBusyAndNeverKept() {
        rig.plays(1, URL);
        rig.outside.resolves(HOST, new OutsideArtSource.Resolution.Failed(new ArtResult.Interrupted()));

        assertThat(problem(rig.room(1)).type()).isEqualTo(ProblemType.BUSY);
        rig.room(1);
        assertThat(rig.outside.lookups(HOST)).isEqualTo(2);
    }
}
