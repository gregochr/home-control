package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;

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

    private static CallResult<String> timeout(boolean own) {
        return new CallResult.TimedOut<>(Step.PLAY, own);
    }

    @Test
    void aTrackedPlayerStartsOfflineAndTrackingTwiceIsNotNew() {
        assertThat(health.track(ONE)).isTrue();
        assertThat(health.track(ONE)).isFalse();
        assertThat(health.status(ONE)).isEqualTo(new PlayerStatus(false, false));
        assertThat(changes).isEmpty();
    }

    @Test
    void anUnknownPlayerIsOfflineAndIgnored() {
        health.record(TWO, ok());
        health.reachable(TWO);
        assertThat(health.status(TWO)).isEqualTo(new PlayerStatus(false, false));
        assertThat(changes).isEmpty();
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(0, 0, 0));
    }

    @Test
    void aSuccessfulCallBringsAPlayerOnlineOnceAndIsToldOnce() {
        track();
        health.record(ONE, ok());
        health.record(ONE, ok());
        assertThat(health.status(ONE).online()).isTrue();
        assertThat(changes).containsExactly(ONE);
    }

    @Test
    void aRefusalMeansTheSpeakerAnswered() {
        track();
        health.record(ONE, new CallResult.Refused<String>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void everyUnreachableReasonIsAHardFailure() {
        for (Reason reason : Reason.values()) {
            PlayerHealth local = new PlayerHealth(player -> { }, clock.ticker());
            local.track(ONE);
            local.record(ONE, ok());
            local.record(ONE, new CallResult.Unreachable<String>(reason, Step.PLAY));
            assertThat(local.status(ONE).online()).as(reason.name()).isFalse();
        }
    }

    @Test
    void oneTimeoutIsNotOfflineButTwoInARowAre() {
        track();
        health.record(ONE, ok());
        health.record(ONE, timeout(true));
        assertThat(health.status(ONE).online()).isTrue();
        health.record(ONE, timeout(true));
        assertThat(health.status(ONE).online()).isFalse();
        assertThat(changes).containsExactly(ONE, ONE);
    }

    @Test
    void aSuccessBetweenTimeoutsResetsTheCount() {
        track();
        health.record(ONE, ok());
        health.record(ONE, timeout(true));
        health.record(ONE, ok());
        health.record(ONE, timeout(true));
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aCallCutShortByACommandsDeadlineNeverCounts() {
        track();
        health.record(ONE, ok());
        health.record(ONE, timeout(false));
        health.record(ONE, timeout(false));
        health.record(ONE, timeout(false));
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aBadAnswerIsNeutralButBreaksARunOfTimeouts() {
        track();
        health.record(ONE, ok());
        health.record(ONE, timeout(true));
        health.record(ONE, new CallResult.BadAnswer<String>(Step.PLAY, BadReason.UNPARSEABLE));
        health.record(ONE, timeout(true));
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aBadAnswerDoesNotBringAnOfflinePlayerOnline() {
        track();
        health.record(ONE, new CallResult.BadAnswer<String>(Step.PLAY, BadReason.HTTP_STATUS));
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void aDisabledApiIsSetLoggedOnceAndClearedByTheNextSuccess() {
        track();
        try (LogCapture log = new LogCapture()) {
            health.record(ONE, new CallResult.ApiDisabled<String>(Step.PLAY));
            health.record(ONE, new CallResult.ApiDisabled<String>(Step.PLAY));
            assertThat(health.status(ONE).apiDisabled()).isTrue();
            assertThat(log.messages()).filteredOn(message -> message.contains("401 or 403")).hasSize(1);
            assertThat(log.everything()).noneMatch(line -> line.contains(FakeIds.PLAYER_1));
        }
        assertThat(health.counts().apiDisabled()).isEqualTo(1);
        health.record(ONE, ok());
        assertThat(health.status(ONE).apiDisabled()).isFalse();
        assertThat(health.counts().apiDisabled()).isZero();
    }

    @Test
    void aSubscribeOrRenewalThatCouldNotConnectMarksThePlayerOffline() {
        track();
        health.reachable(ONE);
        health.hardFailure(ONE);
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void countsAndRetain() {
        health.track(ONE);
        health.track(TWO);
        health.reachable(ONE);
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(2, 1, 0));
        health.retain(Set.of(TWO));
        assertThat(health.counts()).isEqualTo(new PlayerHealth.Counts(1, 0, 0));
        assertThat(health.status(ONE).online()).isFalse();
    }

    @Test
    void hardFailureAndApiDisabledClearTheTimeoutRun() {
        track();
        health.reachable(ONE);
        health.timedOut(ONE);
        health.apiDisabled(ONE);
        health.timedOut(ONE);
        assertThat(health.status(ONE).online()).isTrue();
        health.hardFailure(ONE);
        health.reachable(ONE);
        health.timedOut(ONE);
        assertThat(health.status(ONE).online()).isTrue();
    }

    @Test
    void aPlayerIsUsableOnlyWhileOnlineAndNotApiDisabled() {
        track();
        assertThat(health.usable(ONE)).isFalse();
        health.record(ONE, ok());
        assertThat(health.usable(ONE)).isTrue();
        health.record(ONE, new CallResult.ApiDisabled<String>(Step.PLAY));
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
        health.reachable(ONE);
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed());
            health.hardFailure(ONE);
            health.timedOut(ONE);
            assertThat(available(log)).as("still offline: nothing more").hasSize(1);
            health.reachable(ONE);
            health.reachable(ONE);
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed(),
                "A speaker is back online player=" + ONE.hashed());
            assertThat(log.everything()).noneMatch(line -> line.contains(FakeIds.PLAYER_1));
        }
    }

    @Test
    void aPlayerThatFirstComesOnlineAfterTrackingIsNotLoggedAsBackAndOneOfflineAtTheStartIsNotLoggedAsGone() {
        track();
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            health.reachable(ONE);
            assertThat(available(log)).isEmpty();
        }
    }

    @Test
    void twoTimeoutsInARowAreLoggedAsOfflineToo() {
        track();
        health.reachable(ONE);
        try (LogCapture log = new LogCapture()) {
            health.timedOut(ONE);
            assertThat(available(log)).isEmpty();
            health.timedOut(ONE);
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed());
        }
    }

    @Test
    void aFlappingPlayerIsLoggedAtMostOncePerGapAndAReturnIsOnlyLoggedForAnOfflineThatWas() {
        track();
        health.reachable(ONE);
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            health.reachable(ONE);
            assertThat(available(log)).hasSize(2);

            clock.advance(PlayerHealth.LOG_GAP.minusMillis(1));
            health.hardFailure(ONE);
            health.reachable(ONE);
            health.hardFailure(ONE);
            health.reachable(ONE);
            assertThat(available(log)).as("inside the gap: nothing, and no stray 'back'").hasSize(2);

            clock.advance(Duration.ofMillis(1));
            health.hardFailure(ONE);
            assertThat(available(log)).hasSize(3);
            health.reachable(ONE);
            assertThat(available(log)).hasSize(4);
            assertThat(health.status(ONE).online()).isTrue();
        }
    }

    @Test
    void aFlapThatEndsOfflineIsCaughtUpByTheNextUpdateAfterTheGapSoTheLogNeverEndsOnBack() {
        track();
        health.reachable(ONE);
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            health.reachable(ONE);
            health.hardFailure(ONE);
            assertThat(available(log)).as("offline, back; the second offline is held back").hasSize(2);

            health.hardFailure(ONE);
            assertThat(available(log)).as("inside the gap").hasSize(2);

            clock.advance(PlayerHealth.LOG_GAP);
            health.hardFailure(ONE);
            assertThat(available(log)).hasSize(3);
            assertThat(available(log).get(2)).contains("still offline").contains("player=" + ONE.hashed());

            clock.advance(PlayerHealth.LOG_GAP);
            health.hardFailure(ONE);
            assertThat(available(log)).as("said once").hasSize(3);
        }
    }

    @Test
    void anOfflineHeldBackThatEndedBeforeTheGapDoesNotLeaveABackLineOrACatchUp() {
        track();
        health.reachable(ONE);
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            health.reachable(ONE);
            health.hardFailure(ONE);
            health.reachable(ONE);
            clock.advance(PlayerHealth.LOG_GAP);
            health.reachable(ONE);
            health.hardFailure(ONE);
            assertThat(available(log)).hasSize(3);
            assertThat(available(log).get(2)).contains("went offline");
        }
    }

    @Test
    void eachPlayerHasItsOwnGap() {
        track();
        health.track(TWO);
        health.reachable(ONE);
        health.reachable(TWO);
        try (LogCapture log = new LogCapture()) {
            health.hardFailure(ONE);
            health.hardFailure(TWO);
            assertThat(available(log)).containsExactly("A speaker went offline player=" + ONE.hashed(),
                "A speaker went offline player=" + TWO.hashed());
        }
    }
}
