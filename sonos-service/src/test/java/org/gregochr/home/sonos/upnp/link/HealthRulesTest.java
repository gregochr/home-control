package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Set;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/**
 * How the checks and the health rules work together, on a manual clock. A check is scripted: it takes the mark, lets
 * {@code during} happen while it is in flight, then ends as {@code speaker} says, telling health what a real check
 * would ({@code RecoveryCheckTest} covers that a real one does).
 */
class HealthRulesTest {

    private static final PlayerId ONE = FakeIds.player(1);
    private static final Duration PROBE = Duration.ofSeconds(60);

    private enum Speaker {
        ANSWERS, SILENT, UNREACHABLE
    }

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final CheckExecutor executor = new CheckExecutor();
    private final List<PlayerId> changes = new ArrayList<>();
    private final PlayerHealth health = new PlayerHealth(changes::add, clock.ticker());
    /** When each check started, in seconds since the test began. */
    private final List<Long> started = new ArrayList<>();
    private final long beginning = clock.ticker().getAsLong();
    private int offlines;
    private Speaker speaker = Speaker.ANSWERS;
    private Runnable during = () -> { };
    private final SpeakerChecks<String> checks = new SpeakerChecks<>(clock.ticker(), scheduler, executor,
        health::tracks, this::check);

    private String check(PlayerId player) {
        started.add(Duration.ofNanos(clock.ticker().getAsLong() - beginning).toSeconds());
        PlayerHealth.Mark mark = health.mark(player);
        Speaker says = speaker;
        during.run();
        switch (says) {
            case ANSWERS -> health.reachable(player);
            case SILENT -> offlines += health.silent(player, mark) ? 1 : 0;
            case UNREACHABLE -> health.hardFailure(player, mark);
        }
        return "checked";
    }

    /** A player that is tracked, wired to the checks, online and past the two minutes of its appearance. */
    private void settled() {
        health.watch(checks);
        health.track(ONE);
        health.reachable(ONE);
        advance(600);
        started.clear();
        changes.clear();
    }

    /** A player that is online, with no checks wired up: the test makes each one itself. */
    private void unwired() {
        health.track(ONE);
        health.reachable(ONE);
    }

    private void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    private boolean online() {
        return health.status(ONE).online();
    }

    /** The probe, once a period, as the link schedules it. */
    private void probing() {
        scheduler.scheduleAtFixedRate(() -> checks.periodic(ONE), PROBE, PROBE);
    }

    private static CallResult<String> timedOut() {
        return new CallResult.TimedOut<>(Step.PLAY);
    }

    @Test
    void oneStallSeenByTwoCallsAsksForOneCheckAndNeverMarksOffline() {
        settled();
        executor.hold();
        health.record(ONE, timedOut());
        health.record(ONE, timedOut());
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
        health.record(ONE, new CallResult.TimedOut<>(Step.ADD_TO_QUEUE));
        assertThat(started).hasSize(1);
        assertThat(online()).isTrue();
        assertThat(changes).isEmpty();
    }

    @Test
    void twoSilentChecksTenSecondsApartMarkThePlayerOfflineOnceAndNotTheFirst() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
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
        during = () -> health.reachable(ONE);
        health.record(ONE, timedOut());
        during = () -> { };
        advance(9);
        // Nothing was counted, so the next silent check is only the first.
        health.record(ONE, timedOut());
        advance(1);
        assertThat(online()).isTrue();
    }

    @Test
    void anAnswerThatClearsACountedSilenceStartsTheCountAgain() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
        health.record(ONE, new CallResult.Ok<>("x"));
        advance(10);
        assertThat(online()).isTrue();
    }

    @Test
    void aPlayerForgottenAndTrackedAgainDuringACheckHasNothingCounted() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
        during = () -> {
            health.retain(Set.of());
            health.track(ONE);
            health.reachable(ONE);
        };
        advance(10);
        during = () -> { };
        assertThat(online()).isTrue();
        assertThat(offlines).isZero();
    }

    @Test
    void aChangedAddressClearsWhatWasCountedAndVoidsACheckInFlight() {
        settled();
        health.address(ONE, address(1400));
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
        health.address(ONE, address(1400));
        health.address(ONE, address(1401));
        advance(10);
        assertThat(online()).isTrue();
        // The check just made was counted as a first one; a move during the second voids it.
        during = () -> health.address(ONE, address(1402));
        advance(10);
        assertThat(online()).isTrue();
        assertThat(offlines).isZero();
        health.address(FakeIds.player(2), address(1400));
    }

    private static InetSocketAddress address(int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }

    @Test
    void anUnchangedAddressKeepsTheCount() {
        settled();
        health.address(ONE, address(1400));
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
        health.address(ONE, address(1400));
        advance(10);
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureMarksOfflineAtOnceAndThePlayerIsBackWithinTenSeconds() {
        settled();
        health.record(ONE, new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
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
        health.answered(ONE);
        health.record(ONE, call, new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(online()).isTrue();
        health.record(ONE, health.mark(ONE), new CallResult.Unreachable<String>(Reason.NO_ROUTE, Step.PLAY));
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureFromACheckThatStartedBeforeAnAnswerCountsForNothing() {
        settled();
        speaker = Speaker.UNREACHABLE;
        during = () -> health.reachable(ONE);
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
        health.hardFailure(ONE);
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
        health.hardFailure(ONE);
        started.clear();
        advance(60);
        assertThat(started.size()).isGreaterThanOrEqualTo(6);
    }

    @Test
    void offlineASignOfLifeBringsItOnlineAfterOneRoundTripWithNoWaitForTheNextCheck() {
        settled();
        health.hardFailure(ONE);
        started.clear();
        health.signOfLife(ONE);
        assertThat(started).hasSize(1);
        assertThat(online()).isTrue();
    }

    @Test
    void aSignOfLifeNeverSetsThePlayerOnlineItself() {
        settled();
        health.hardFailure(ONE);
        speaker = Speaker.SILENT;
        health.signOfLife(ONE);
        assertThat(online()).isFalse();
    }

    @Test
    void offlineASuccessfulCommandBringsItOnlineAtOnce() {
        settled();
        health.hardFailure(ONE);
        health.record(ONE, new CallResult.Ok<>("x"));
        assertThat(online()).isTrue();
    }

    @Test
    void aSignOfLifeFromAPlayerWithACountedSilenceIsCheckedAtOnce() {
        settled();
        speaker = Speaker.SILENT;
        health.record(ONE, timedOut());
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
        health.record(ONE, timedOut());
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
        health.record(ONE, timedOut());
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
        health.record(ONE, timedOut());
        advance(10);
        // Voided once, counted at 5 s, and marked offline by the check that starts 10 s after that one.
        assertThat(online()).isFalse();
        assertThat(Duration.ofNanos(clock.ticker().getAsLong() - from)).isLessThanOrEqualTo(Duration.ofSeconds(25));
    }

    @Test
    void aFloodOfSignsMakesAtMostOneCheckEveryTwoSeconds() {
        settled();
        speaker = Speaker.SILENT;
        health.hardFailure(ONE);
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
        health.reachable(ONE);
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
        health.hardFailure(ONE);
        health.answered(ONE);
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
