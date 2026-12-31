package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** How the checks and the health rules mark a player offline and bring it back. */
class HealthRulesTest extends HealthRig {

    @Test
    void timeoutsOfOtherCallsNeverCountHoweverFarApartTheyAre() {
        unwired();
        for (int i = 0; i < 3; i++) {
            health.record(ONE, health.mark(ONE), timedOut());
            clock.advance(Duration.ofSeconds(11));
        }
        assertThat(online()).isTrue();
    }

    @Test
    void oneStallSeenByTwoCallsAsksForOneCheckAndNeverMarksOffline() {
        settled();
        executor.hold();
        health.record(ONE, health.mark(ONE), timedOut());
        health.record(ONE, health.mark(ONE), timedOut());
        assertThat(executor.waiting()).isEqualTo(1);
        assertThat(online()).isTrue();
        executor.release();
        advance(60);
        assertThat(online()).isTrue();
        assertThat(changes).isEmpty();
    }

    @Test
    void aSlowAddWhoseSpeakerAnswersTheCheckLeavesItOnline() {
        settled();
        health.record(ONE, health.mark(ONE), new CallResult.TimedOut<>(Step.ADD_TO_QUEUE));
        assertThat(started).hasSize(1);
        assertThat(online()).isTrue();
        assertThat(changes).isEmpty();
    }

    @Test
    void twoSilentChecksTenSecondsApartMarkThePlayerOfflineOnceAndNotTheFirst() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        assertThat(started).hasSize(1);
        assertThat(online()).isTrue();
        advance(9);
        assertThat(online()).isTrue();
        advance(1);
        assertThat(started).hasSize(2);
        assertThat(online()).isFalse();
        assertThat(offlines).isEqualTo(1);
        assertThat(changes).containsExactly(ONE);
        advance(60);
        assertThat(offlines).isEqualTo(1);
    }

    @Test
    void aSecondSilentCheckThatStartedLessThanTenSecondsAfterTheFirstDoesNotCount() {
        unwired();
        PlayerHealth.Mark first = health.mark(ONE);
        assertThat(health.silent(ONE, first)).isFalse();
        scheduler.advance(Duration.ofMillis(9999));
        PlayerHealth.Mark tooSoon = health.mark(ONE);
        assertThat(health.silent(ONE, tooSoon)).isFalse();
        assertThat(online()).isTrue();
        scheduler.advance(Duration.ofMillis(1));
        assertThat(health.silent(ONE, health.mark(ONE))).isTrue();
    }

    @Test
    void anAnswerWhileACheckIsInFlightMakesItsSilenceCountForNothing() {
        settled();
        speaker = Speaker.SILENT;
        during = () -> health.reachable(ONE, health.mark(ONE));
        health.record(ONE, health.mark(ONE), timedOut());
        during = () -> { };
        advance(9);
        // Nothing was counted, so the next silent check is only the first.
        health.record(ONE, health.mark(ONE), timedOut());
        advance(1);
        assertThat(online()).isTrue();
    }

    @Test
    void anAnswerThatClearsACountedSilenceStartsTheCountAgain() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        health.record(ONE, health.mark(ONE), new CallResult.Ok<>("x"));
        advance(10);
        assertThat(online()).isTrue();
    }

    @Test
    void aPlayerForgottenAndTrackedAgainDuringACheckHasNothingCounted() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        during = () -> {
            health.follow(Set.of());
            health.track(ONE);
            health.reachable(ONE, health.mark(ONE));
        };
        advance(10);
        during = () -> { };
        assertThat(online()).isTrue();
        assertThat(offlines).isZero();
    }

    @Test
    void aMarkFromBeforeAPlayerWasForgottenCountsForNothingThoughItsCountsAgree() {
        unwired();
        PlayerHealth.Mark old = health.mark(ONE);
        health.follow(Set.of());
        unwired();
        assertThat(health.hardFailure(ONE, old)).isFalse();
        assertThat(online()).isTrue();
        assertThat(health.silent(ONE, old)).isFalse();
        scheduler.advance(Duration.ofSeconds(10));
        // Nothing was counted by the old mark, so this is only the first.
        assertThat(health.silent(ONE, health.mark(ONE))).isFalse();
        assertThat(online()).isTrue();
    }

    @Test
    void aChangedAddressClearsWhatWasCountedAndVoidsACheckInFlight() {
        settled();
        health.located(ONE, address(1400), 1);
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        health.located(ONE, address(1400), 1);
        health.located(ONE, address(1401), 1);
        advance(10);
        assertThat(online()).isTrue();
        // The check just made was counted as a first one; a move during the second voids it.
        during = () -> health.located(ONE, address(1402), 1);
        advance(10);
        during = () -> { };
        health.record(ONE, health.mark(ONE), timedOut());
        // The voided check counted nothing, so this silent one is only the first.
        assertThat(online()).isTrue();
        assertThat(offlines).isZero();
        health.located(FakeIds.player(2), address(1400), 1);
        assertThat(health.tracks(FakeIds.player(2))).isFalse();
    }

    @Test
    void anUnchangedAddressKeepsTheCount() {
        settled();
        health.located(ONE, address(1400), 1);
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        health.located(ONE, address(1400), 1);
        advance(10);
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureMarksOfflineAtOnceAndThePlayerIsBackWithinTenSeconds() {
        settled();
        health.record(ONE, health.mark(ONE), new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(online()).isFalse();
        assertThat(started).isEmpty();
        advance(9);
        assertThat(online()).isFalse();
        advance(1);
        assertThat(online()).isTrue();
    }

    @Test
    void aLateHardFailureFromACallThatStartedBeforeTheLatestAnswerCountsForNothing() {
        settled();
        PlayerHealth.Mark call = health.mark(ONE);
        health.answered(ONE, health.mark(ONE));
        health.record(ONE, call, new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(online()).isTrue();
        health.record(ONE, health.mark(ONE), new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureFromACheckThatStartedBeforeAnAnswerCountsForNothing() {
        settled();
        speaker = Speaker.UNREACHABLE;
        during = () -> health.reachable(ONE, health.mark(ONE));
        checks.periodic(ONE);
        assertThat(online()).isTrue();
    }

    @Test
    void offForThreeMinutesTheQuickChecksEndAtTwoAndTheProbeFindsItBack() {
        settled();
        probing();
        offForAndBack(180);
    }

    @Test
    void offForHalfAnHourTheSame() {
        settled();
        probing();
        offForAndBack(1800);
    }

    private void offForAndBack(long seconds) {
        speaker = Speaker.UNREACHABLE;
        health.hardFailure(ONE, health.mark(ONE));
        started.clear();
        advance(130);
        long withQuick = started.size();
        // Every ten seconds, the probe among them.
        assertThat(withQuick).isGreaterThanOrEqualTo(12);
        advance(seconds - 130);
        // After the quick period, only the probe: one a minute.
        assertThat(started.size() - withQuick).isEqualTo((seconds - 120) / 60);
        speaker = Speaker.ANSWERS;
        advance(60);
        assertThat(online()).isTrue();
        // Lost again, the quick checks start again.
        advance(600);
        speaker = Speaker.UNREACHABLE;
        health.hardFailure(ONE, health.mark(ONE));
        started.clear();
        advance(60);
        assertThat(started.size()).isGreaterThanOrEqualTo(6);
    }

    @Test
    void offlineASignOfLifeBringsItOnlineAfterOneRoundTripWithNoWaitForTheNextCheck() {
        settled();
        health.hardFailure(ONE, health.mark(ONE));
        started.clear();
        health.signOfLife(ONE);
        assertThat(started).hasSize(1);
        assertThat(online()).isTrue();
    }

    @Test
    void aSignOfLifeNeverSetsThePlayerOnlineItself() {
        settled();
        health.hardFailure(ONE, health.mark(ONE));
        speaker = Speaker.SILENT;
        health.signOfLife(ONE);
        assertThat(online()).isFalse();
    }

    @Test
    void offlineASuccessfulCommandBringsItOnlineAtOnce() {
        settled();
        health.hardFailure(ONE, health.mark(ONE));
        health.record(ONE, health.mark(ONE), new CallResult.Ok<>("x"));
        assertThat(online()).isTrue();
    }

    @Test
    void aSignOfLifeFromAPlayerWithACountedSilenceIsCheckedAtOnce() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        advance(3);
        speaker = Speaker.ANSWERS;
        health.signOfLife(ONE);
        assertThat(started).hasSize(2);
        advance(60);
        assertThat(online()).isTrue();
    }

    @Test
    void aHealthyPlayersSignsAskForNothing() {
        settled();
        for (int i = 0; i < 100; i++) {
            health.signOfLife(ONE);
        }
        health.signOfLife(FakeIds.player(2));
        assertThat(started).isEmpty();
    }

    @Test
    void aSilenceFromBeforeASignOfLifeIsNotCountedAndTheCheckItAsksForDecides() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, health.mark(ONE), timedOut());
        during = () -> {
            health.signOfLife(ONE);
            during = () -> { };
            speaker = Speaker.ANSWERS;
        };
        advance(10);
        // The silent check was the second, ten seconds on, but the sign voided it and the check asked for answered.
        assertThat(online()).isTrue();
        assertThat(offlines).isZero();
        assertThat(started).containsExactly(600L, 610L, 610L);
    }

    @Test
    void aSignOfLifeDuringTheFirstSilentCheckOfAHealthyPlayerVoidsItAndItIsCheckedAgain() {
        settled();
        speaker = Speaker.SILENT;
        during = () -> {
            health.signOfLife(ONE);
            during = () -> { };
            speaker = Speaker.ANSWERS;
        };
        health.record(ONE, health.mark(ONE), timedOut());
        assertThat(started).hasSize(2);
        assertThat(online()).isTrue();
    }

    @Test
    void repeatedSignsOfLifeCannotHoldADeadSpeakerOnline() {
        settled();
        speaker = Speaker.SILENT;
        // Every check takes five seconds and a sign arrives while it runs.
        // The signs stop once it is offline, and after twenty checks so that a broken rule fails and does not hang.
        during = () -> {
            for (int i = 0; i < 5 && online() && started.size() <= 20; i++) {
                health.signOfLife(ONE);
                scheduler.advance(Duration.ofSeconds(1));
            }
        };
        long from = clock.ticker().getAsLong();
        health.record(ONE, health.mark(ONE), timedOut());
        advance(10);
        // Voided once, counted at 5 s, and marked offline by the check that starts 10 s after that one.
        assertThat(online()).isFalse();
        assertThat(Duration.ofNanos(clock.ticker().getAsLong() - from)).isLessThanOrEqualTo(Duration.ofSeconds(25));
    }

    @Test
    void aFloodOfSignsMakesAtMostOneCheckEveryTwoSeconds() {
        settled();
        speaker = Speaker.SILENT;
        health.hardFailure(ONE, health.mark(ONE));
        started.clear();
        for (int i = 0; i < 100; i++) {
            health.signOfLife(ONE);
            scheduler.advance(Duration.ofMillis(100));
        }
        // Ten seconds of signs: at 0, 2, 4, 6, 8 and 10 s, plus the quick check at 10 s of the loss.
        assertThat(started).containsExactly(600L, 602L, 604L, 606L, 608L, 610L);
    }

    @Test
    void theNextAnswerAllowsOneMoreSilenceToBeVoided() {
        unwired();
        PlayerHealth.Mark first = health.mark(ONE);
        health.signOfLife(ONE);
        health.silent(ONE, first);
        health.reachable(ONE, health.mark(ONE));
        PlayerHealth.Mark second = health.mark(ONE);
        health.signOfLife(ONE);
        health.silent(ONE, second);
        clock.advance(Duration.ofSeconds(10));
        // Both were voided, so this one is only the first to count.
        assertThat(health.silent(ONE, health.mark(ONE))).isFalse();
    }

    @Test
    void anAnswerOfAnyKindClearsTheCountWithoutBringingThePlayerOnline() {
        settled();
        health.hardFailure(ONE, health.mark(ONE));
        health.answered(ONE, health.mark(ONE));
        assertThat(online()).isFalse();
    }

    @Test
    void aMarkIsTakenWithoutTheMonitorAndDoesNotWaitForIt() throws Exception {
        health.track(ONE);
        synchronized (health) {
            CompletableFuture<PlayerHealth.Mark> mark = CompletableFuture.supplyAsync(() -> health.mark(ONE),
                task -> Thread.ofVirtual().start(task));
            assertThat(mark.get(TestPatience.SECONDS, TimeUnit.SECONDS).of()).isNotNull();
        }
    }
}
