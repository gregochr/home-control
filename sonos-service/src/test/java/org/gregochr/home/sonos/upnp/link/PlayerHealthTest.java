package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.Topologies;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.platform.core.ResourceKey;
import org.junit.jupiter.api.Test;

class PlayerHealthTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final PlayerId TWO = FakeIds.player(2);

    private final List<PlayerId> changes = new ArrayList<>();
    private final ManualClock clock = new ManualClock();
    private final PlayerHealth health = new PlayerHealth(changes::add, clock.ticker());

    private PlayerHealthTest track() {
        health.track(ONE);
        return this;
    }

    private static CallResult<String> ok() {
        return new CallResult.Ok<>("x");
    }

    private static CallResult<String> timeout() {
        return new CallResult.TimedOut<>(Step.PLAY);
    }

    @Test
    void aTrackedPlayerStartsOfflineAndTrackingTwiceIsNotNew() {
        assertThat(health.track(ONE)).isTrue();
        assertThat(health.track(ONE)).isFalse();
        assertUncontacted(health.status(ONE));
        assertThat(changes).isEmpty();
    }

    @Test
    void aSpeakerSilentFromTheStartIsSaidToBeOfflineOnlyAtTheSecondCheck() {
        FakeSonos sonos = new FakeSonos();
        RecordingReports reports = new RecordingReports();
        RoomStates states = new RoomStates(sonos, reports, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        track();
        sonos.status(1, health.status(ONE));
        sonos.publish(Topologies.of(1, 1));

        health.silent(ONE, health.mark(ONE));
        sonos.status(1, health.status(ONE));

        assertOnline(reports, false);

        clock.advance(Duration.ofSeconds(10));
        health.silent(ONE, health.mark(ONE));
        sonos.status(1, health.status(ONE));

        assertOnline(reports, true);
    }

    /** The room and the household show offline either way; only whether that is said changes. */
    private static void assertOnline(RecordingReports reports, boolean said) {
        RoomState room = (RoomState) reports.latest().get(SonosKinds.room(ResourceKey.of("room_1")));
        HomeState home = (HomeState) reports.latest().get(SonosKinds.HOME);
        assertThat(room.online()).isFalse();
        assertThat(home.online()).isFalse();
        assertThat(room.unknown().names().contains("online")).isNotEqualTo(said);
        assertThat(home.unknown().names().contains("online")).isNotEqualTo(said);
    }

    @Test
    void anUnknownPlayerIsOfflineAndIgnored() {
        health.record(TWO, health.mark(TWO), ok());
        health.reachable(TWO, health.mark(TWO));
        assertUncontacted(health.status(TWO));
        assertThat(changes).isEmpty();
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(0, 0, 0));
    }

    @Test
    void aSuccessfulCallBringsAPlayerOnlineOnceAndIsToldOnce() {
        track();
        health.record(ONE, health.mark(ONE), ok());
        health.record(ONE, health.mark(ONE), ok());
        assertThat(health.status(ONE).online()).isTrue();
        assertThat(changes).containsExactly(ONE);
    }

    @Test
    void aRefusalMeansTheSpeakerAnswered() {
        track();
        health.record(ONE, health.mark(ONE), new CallResult.Refused<String>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void everyUnreachableReasonIsAHardFailure() {
        for (Reason reason : Reason.values()) {
            PlayerHealth local = new PlayerHealth(player -> { }, clock.ticker());
            local.track(ONE);
            local.record(ONE, local.mark(ONE), ok());
            local.record(ONE, local.mark(ONE), new CallResult.Unreachable<String>(reason, Step.PLAY));
            assertThat(local.status(ONE).online()).as(reason.name()).isFalse();
        }
    }

    private RecordedAsks watched() {
        RecordedAsks asked = new RecordedAsks();
        health.watch(asked);
        return asked;
    }

    /** A check that was silent, started now. */
    private boolean silentCheck() {
        return health.silent(ONE, health.mark(ONE));
    }

    @Test
    void aTimeoutOfACallOnlyAsksForACheckHoweverOftenItComes() {
        track();
        health.record(ONE, health.mark(ONE), ok());
        RecordedAsks asked = watched();
        health.record(ONE, health.mark(ONE), timeout());
        health.record(ONE, health.mark(ONE), timeout());
        health.timedOut(ONE);
        assertThat(health.status(ONE).online()).isTrue();
        assertThat(asked.calls).containsExactly("ask", "ask", "ask");
    }

    @Test
    void nothingIsAskedForAPlayerThatIsNotTracked() {
        RecordedAsks asked = watched();
        health.timedOut(ONE);
        health.signOfLife(ONE);
        health.record(ONE, health.mark(ONE), timeout());
        assertThat(asked.calls).isEmpty();
    }

    @Test
    void oneSilentCheckIsNotOfflineButTwoInARowAre() {
        track();
        health.record(ONE, health.mark(ONE), ok());
        RecordedAsks asked = watched();
        assertThat(silentCheck()).isFalse();
        assertThat(health.status(ONE).online()).isTrue();
        assertThat(asked.calls).containsExactly("ask");
        clock.advance(PlayerHealth.SILENCE_APART);
        assertThat(silentCheck()).isTrue();
        assertThat(health.status(ONE).online()).isFalse();
        assertThat(asked.calls).containsExactly("ask", "turned");
        assertThat(changes).containsExactly(ONE, ONE);
    }

    @Test
    void anOfflinePlayersSilentCheckAsksForNothing() {
        track();
        silentCheck();
        clock.advance(PlayerHealth.SILENCE_APART);
        silentCheck();
        RecordedAsks asked = watched();
        assertThat(silentCheck()).isFalse();
        assertThat(asked.calls).isEmpty();
    }

    @Test
    void anAnswerBetweenSilentChecksStartsTheCountAgain() {
        track();
        health.record(ONE, health.mark(ONE), ok());
        silentCheck();
        health.record(ONE, health.mark(ONE), ok());
        clock.advance(PlayerHealth.SILENCE_APART);
        silentCheck();
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aBadAnswerIsNeutralButBreaksARunOfSilentChecks() {
        track();
        health.record(ONE, health.mark(ONE), ok());
        silentCheck();
        health.record(ONE, health.mark(ONE), new CallResult.BadAnswer<String>(Step.PLAY, BadReason.UNPARSEABLE));
        clock.advance(PlayerHealth.SILENCE_APART);
        silentCheck();
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void retainingTellsTheChecksOfWhatWasForgotten() {
        health.track(ONE);
        health.track(TWO);
        RecordedAsks asked = watched();
        health.retain(Set.of(TWO));
        assertThat(asked.calls).containsExactly("forgotten " + ONE.hashed());
        assertThat(health.tracks(ONE)).isFalse();
        assertThat(health.tracks(TWO)).isTrue();
    }

    @Test
    void aSignOfLifeAsksAtOnceOnlyWhileInDoubt() {
        track();
        RecordedAsks asked = watched();
        health.signOfLife(ONE);
        assertThat(asked.calls).containsExactly("at once");
        health.reachable(ONE, health.mark(ONE));
        asked.calls.clear();
        health.signOfLife(ONE);
        assertThat(asked.calls).isEmpty();
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aBadAnswerDoesNotBringAnOfflinePlayerOnline() {
        track();
        health.record(ONE, health.mark(ONE), new CallResult.BadAnswer<String>(Step.PLAY, BadReason.HTTP_STATUS));
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void aDisabledApiIsSetLoggedOnceAndClearedByTheNextSuccess() {
        track();
        try (LogCapture log = new LogCapture()) {
            health.record(ONE, health.mark(ONE), new CallResult.ApiDisabled<String>(Step.PLAY));
            health.record(ONE, health.mark(ONE), new CallResult.ApiDisabled<String>(Step.PLAY));
            assertThat(health.status(ONE).apiDisabled()).isTrue();
            assertThat(log.messages()).filteredOn(message -> message.contains("401 or 403")).hasSize(1);
            assertThat(log.everything()).noneMatch(line -> line.contains(FakeIds.PLAYER_1));
        }
        assertThat(health.counts().apiDisabled()).isEqualTo(1);
        health.record(ONE, health.mark(ONE), ok());
        assertThat(health.status(ONE).apiDisabled()).isFalse();
        assertThat(health.counts().apiDisabled()).isZero();
    }

    @Test
    void aSubscribeOrRenewalThatCouldNotConnectMarksThePlayerOffline() {
        track();
        health.reachable(ONE, health.mark(ONE));
        health.hardFailure(ONE, health.mark(ONE));
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void countsAndRetain() {
        health.track(ONE);
        health.track(TWO);
        health.reachable(ONE, health.mark(ONE));
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(2, 1, 0));
        health.retain(Set.of(TWO));
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(1, 0, 0));
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void hardFailureAndApiDisabledClearTheCountedSilence() {
        track();
        health.reachable(ONE, health.mark(ONE));
        silentCheck();
        health.apiDisabled(ONE, health.mark(ONE));
        clock.advance(PlayerHealth.SILENCE_APART);
        silentCheck();
        assertThat(health.status(ONE).online()).isTrue();
        health.hardFailure(ONE, health.mark(ONE));
        health.reachable(ONE, health.mark(ONE));
        clock.advance(PlayerHealth.SILENCE_APART);
        silentCheck();
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aPlayerIsUsableOnlyWhileOnlineAndNotApiDisabled() {
        track();
        assertThat(health.usable(ONE)).isFalse();
        health.record(ONE, health.mark(ONE), ok());
        assertThat(health.usable(ONE)).isTrue();
        health.record(ONE, health.mark(ONE), new CallResult.ApiDisabled<String>(Step.PLAY));
        assertThat(health.usable(ONE)).isFalse();
        assertThat(health.usable(TWO)).isFalse();
    }

    private static List<String> available(LogCapture log) {
        return log.events().stream().filter(event -> event.getLevel().equals(Level.INFO))
            .map(event -> event.getFormattedMessage()).toList();
    }

    @Test
    void aPlayerGoingOfflineAndComingBackIsLoggedOnceEachAtInfoByItsHashedIdOnly() {
        track();
        health.reachable(ONE, health.mark(ONE));
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed());
            health.hardFailure(ONE, health.mark(ONE));
            silentCheck();
            assertThat(available(log)).as("still offline: nothing more").hasSize(1);
            health.reachable(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed(),
                "A speaker is back online player=" + ONE.hashed());
            assertThat(log.everything()).noneMatch(line -> line.contains(FakeIds.PLAYER_1));
        }
    }

    @Test
    void aPlayerThatFirstComesOnlineAfterTrackingIsNotLoggedAsBackAndOneOfflineAtTheStartIsNotLoggedAsGone() {
        track();
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            assertThat(available(log)).isEmpty();
        }
    }

    @Test
    void twoSilentChecksInARowAreLoggedAsOfflineToo() {
        track();
        health.reachable(ONE, health.mark(ONE));
        try (LogCapture log = new LogCapture()) {
            silentCheck();
            assertThat(available(log)).isEmpty();
            clock.advance(PlayerHealth.SILENCE_APART);
            silentCheck();
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed());
        }
    }

    @Test
    void aFlappingPlayerIsLoggedAtMostOncePerGapAndAReturnIsOnlyLoggedForAnOfflineThatWas() {
        track();
        health.reachable(ONE, health.mark(ONE));
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            assertThat(available(log)).hasSize(2);

            clock.advance(PlayerHealth.LOG_GAP.minusMillis(1));
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            assertThat(available(log)).as("inside the gap: nothing, and no stray 'back'").hasSize(2);

            clock.advance(Duration.ofMillis(1));
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).hasSize(3);
            health.reachable(ONE, health.mark(ONE));
            assertThat(available(log)).hasSize(4);
            assertThat(health.status(ONE).online()).isTrue();
        }
    }

    @Test
    void aFlapThatEndsOfflineIsCaughtUpByTheNextUpdateAfterTheGapSoTheLogNeverEndsOnBack() {
        track();
        health.reachable(ONE, health.mark(ONE));
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).as("offline, back; the second offline is held back").hasSize(2);

            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).as("inside the gap").hasSize(2);

            clock.advance(PlayerHealth.LOG_GAP);
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).hasSize(3);
            assertThat(available(log).get(2)).contains("still offline").contains("player=" + ONE.hashed());

            clock.advance(PlayerHealth.LOG_GAP);
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).as("said once").hasSize(3);
        }
    }

    @Test
    void anOfflineHeldBackThatEndedBeforeTheGapDoesNotLeaveABackLineOrACatchUp() {
        track();
        health.reachable(ONE, health.mark(ONE));
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            health.hardFailure(ONE, health.mark(ONE));
            health.reachable(ONE, health.mark(ONE));
            clock.advance(PlayerHealth.LOG_GAP);
            health.reachable(ONE, health.mark(ONE));
            health.hardFailure(ONE, health.mark(ONE));
            assertThat(available(log)).hasSize(3);
            assertThat(available(log).get(2)).contains("went offline");
        }
    }

    @Test
    void eachPlayerHasItsOwnGap() {
        track();
        health.track(TWO);
        health.reachable(ONE, health.mark(ONE));
        health.reachable(TWO, health.mark(TWO));
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE, health.mark(ONE));
            health.hardFailure(TWO, health.mark(TWO));
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed(),
                "A speaker went offline player=" + TWO.hashed());
        }
    }

    @Test
    void theListenerIsToldWhenOnlyTheApiBecomesDisabled() {
        health.track(ONE);
        health.reachable(ONE, health.mark(ONE));
        changes.clear();
        health.apiDisabled(ONE, health.mark(ONE));
        assertThat(changes).containsExactly(ONE);
    }

    /** Nothing is said of it, and it shows as neither online nor refusing. */
    private static void assertUncontacted(PlayerStatus status) {
        assertThat(status.reachable().said()).isFalse();
        assertThat(status.refuses().said()).isFalse();
        assertThat(status.online()).isFalse();
        assertThat(status.apiDisabled()).isFalse();
    }

    @Test
    void aPlayerBackBeforeAnyoneLooksIsStillSaidToHaveBeenUnusable() {
        PlayerId player = FakeIds.player(1);
        List<PlayerId> unusable = new ArrayList<>();
        health.track(player);
        health.reachable(player, health.mark(player));
        health.onUnusable(unusable::add);
        AtomicBoolean back = new AtomicBoolean();
        health.watch(new HealthWatcher() {
            @Override
            public void ask(PlayerId asked) {
            }

            @Override
            public void askAtOnce(PlayerId asked) {
            }

            @Override
            public void turned(PlayerId turned) {
                if (!back.getAndSet(true)) {
                    health.reachable(turned, health.mark(turned));
                }
            }

            @Override
            public void forgotten(PlayerId gone) {
            }
        });

        health.hardFailure(player, health.mark(player));

        assertThat(health.usable(player)).isTrue();
        assertThat(unusable).containsExactly(player);
    }
    @Test
    void aPlayerAlreadyUnusableIsNotSaidToBecomeSoAgain() {
        List<PlayerId> unusable = new ArrayList<>();
        health.track(ONE);
        health.reachable(ONE, health.mark(ONE));
        health.onUnusable(unusable::add);
        health.hardFailure(ONE, health.mark(ONE));

        health.hardFailure(ONE, health.mark(ONE));

        assertThat(unusable).containsExactly(ONE);
    }
}
