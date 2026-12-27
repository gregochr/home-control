package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.atomic.AtomicLong;
import java.util.Set;

import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.junit.jupiter.api.Test;

/** What outdates or voids a result: the order calls started in, and signs of life. */
class HealthOrderTest extends HealthRig {

    @Test
    void theSecondSilentCheckCountsThoughTheFirstRanLaterThanItWasStarted() {
        settled();
        speaker = Speaker.SILENT;
        executor.hold();
        health.record(ONE, health.mark(ONE), timedOut());
        // The check is started here and runs five milliseconds later.
        clock.advance(Duration.ofMillis(5));
        executor.release();
        scheduler.advance(Duration.ofSeconds(10).minusMillis(5));
        assertThat(started).hasSize(2);
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureOfACheckThatStartedBeforeASignIsVoidedAndTheNextCheckDecides() {
        settled();
        speaker = Speaker.UNREACHABLE;
        List<Boolean> onlineAtTheNext = new ArrayList<>();
        during = () -> {
            health.signOfLife(ONE);
            during = () -> onlineAtTheNext.add(online());
        };
        checks.periodic(ONE);
        assertThat(onlineAtTheNext).containsExactly(true);
        assertThat(started).hasSize(2);
        assertThat(online()).isFalse();
    }

    @Test
    void offlineACheckThatFailsAfterASignIsMadeAgainAtOnceAndFindsThePlayer() {
        settled();
        health.hardFailure(ONE, health.mark(ONE));
        started.clear();
        speaker = Speaker.UNREACHABLE;
        during = () -> {
            health.signOfLife(ONE);
            speaker = Speaker.ANSWERS;
            during = () -> { };
        };
        checks.periodic(ONE);
        assertThat(started).hasSize(2);
        assertThat(online()).isTrue();
    }

    @Test
    void aSignDuringEveryCheckCannotKeepADeadSpeakerOnline() {
        settled();
        speaker = Speaker.UNREACHABLE;
        during = () -> {
            if (started.size() <= 20) {
                health.signOfLife(ONE);
            }
        };
        checks.periodic(ONE);
        assertThat(started).hasSize(2);
        assertThat(online()).isFalse();
    }

    @Test
    void allThatStartedBeforeTheVoidingSignIsVoidAndNothingStartedAfterItIs() {
        unwired();
        PlayerHealth.Mark parallel = health.mark(ONE);
        health.signOfLife(ONE);
        assertThat(health.hardFailure(ONE, parallel)).isFalse();
        assertThat(health.hardFailure(ONE, parallel)).isFalse();
        assertThat(online()).isTrue();
        PlayerHealth.Mark after = health.mark(ONE);
        health.signOfLife(ONE);
        assertThat(health.hardFailure(ONE, after)).isTrue();
        assertThat(online()).isFalse();
    }

    @Test
    void anAnswerFromBeforeACountedHardFailureDoesNotBringThePlayerBack() {
        unwired();
        RecordedAsks asked = new RecordedAsks();
        health.watch(asked);
        PlayerHealth.Mark item = health.mark(ONE);
        clock.advance(Duration.ofSeconds(1));
        PlayerHealth.Mark between = health.mark(ONE);
        clock.advance(Duration.ofSeconds(1));
        assertThat(health.hardFailure(ONE, health.mark(ONE))).isTrue();
        asked.calls.clear();
        health.record(ONE, item, new CallResult.Ok<>("x"));
        assertThat(online()).isFalse();
        assertThat(asked.calls).containsExactly("ask");
        // A failure of an older call, counted afterwards, does not make the later one any older.
        health.hardFailure(ONE, item);
        health.record(ONE, between, new CallResult.Refused<String>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        assertThat(online()).isFalse();
        clock.advance(Duration.ofSeconds(1));
        health.record(ONE, health.mark(ONE), new CallResult.Ok<>("x"));
        assertThat(online()).isTrue();
    }

    @Test
    void anAnswerFromBeforeACountedSilenceDoesNotClearIt() {
        unwired();
        PlayerHealth.Mark item = health.mark(ONE);
        clock.advance(Duration.ofSeconds(1));
        health.silent(ONE, health.mark(ONE));
        health.record(ONE, item, new CallResult.BadAnswer<String>(Step.PLAY, BadReason.UNPARSEABLE));
        clock.advance(Duration.ofSeconds(10));
        assertThat(health.silent(ONE, health.mark(ONE))).isTrue();
    }

    @Test
    void anAnswerFromBeforeAPlayerWasForgottenDoesNotSetItOnline() {
        unwired();
        PlayerHealth.Mark old = health.mark(ONE);
        health.retain(Set.of());
        health.track(ONE);
        health.record(ONE, old, new CallResult.Ok<>("x"));
        assertThat(online()).isFalse();
    }

    @Test
    void aHardFailureThatALaterAnswerOutdatesAsksForACheck() {
        unwired();
        RecordedAsks asked = new RecordedAsks();
        health.watch(asked);
        PlayerHealth.Mark call = health.mark(ONE);
        health.answered(ONE, health.mark(ONE));
        assertThat(health.hardFailure(ONE, call)).isFalse();
        assertThat(asked.calls).containsExactly("ask");
    }

    @Test
    void anOfflinePlayerThatHasMovedOrRestartedIsCheckedAtOnce() {
        settled();
        health.located(ONE, address(1400), 1);
        health.located(ONE, address(1401), 2);
        assertThat(started).as("online").isEmpty();
        speaker = Speaker.UNREACHABLE;
        health.hardFailure(ONE, health.mark(ONE));
        health.located(ONE, address(1401), 2);
        assertThat(started).as("unchanged").isEmpty();
        health.located(ONE, address(1402), 2);
        assertThat(started).as("moved").hasSize(1);
        clock.advance(Duration.ofSeconds(2));
        health.located(ONE, address(1402), 3);
        assertThat(started).as("restarted").hasSize(2);
    }

    @Test
    void theWatcherIsNeverAskedInsideTheHealthMonitor() {
        List<String> asked = new ArrayList<>();
        List<String> locked = new ArrayList<>();
        health.watch(new HealthWatcher() {
            private void note(String call) {
                asked.add(call);
                if (Thread.holdsLock(health)) {
                    locked.add(call);
                }
            }

            @Override
            public void ask(PlayerId player) {
                note("ask");
            }

            @Override
            public void askAtOnce(PlayerId player) {
                note("askAtOnce");
            }

            @Override
            public void turned(PlayerId player) {
                note("turned");
            }

            @Override
            public void forgotten(PlayerId player) {
                note("forgotten");
            }
        });
        unwired();
        health.timedOut(ONE);
        health.silent(ONE, health.mark(ONE));
        PlayerHealth.Mark mark = health.mark(ONE);
        health.signOfLife(ONE);
        health.silent(ONE, mark);
        health.hardFailure(ONE, mark);
        health.answered(ONE, health.mark(ONE));
        health.hardFailure(ONE, mark);
        health.located(ONE, address(1400), 1);
        clock.advance(Duration.ofSeconds(1));
        health.hardFailure(ONE, health.mark(ONE));
        health.signOfLife(ONE);
        health.located(ONE, address(1401), 1);
        health.reachable(ONE, mark);
        health.retain(Set.of());
        assertThat(asked).contains("ask", "askAtOnce", "turned", "forgotten");
        assertThat(locked).isEmpty();
    }

    @Test
    void theLatestOfSeveralFailuresIsWhatAnAnswerIsMeasuredAgainst() {
        unwired();
        health.hardFailure(ONE, health.mark(ONE));
        clock.advance(Duration.ofSeconds(1));
        health.record(ONE, health.mark(ONE), new CallResult.Ok<>("x"));
        clock.advance(Duration.ofSeconds(1));
        PlayerHealth.Mark between = health.mark(ONE);
        clock.advance(Duration.ofSeconds(1));
        health.hardFailure(ONE, health.mark(ONE));
        health.record(ONE, between, new CallResult.Ok<>("x"));
        assertThat(online()).isFalse();
    }

    @Test
    void theOrderHoldsOnATickerThatReadsBelowZero() {
        AtomicLong reading = new AtomicLong(-3_000_000_000L);
        PlayerHealth below = new PlayerHealth(player -> { }, reading::get);
        below.track(ONE);
        below.reachable(ONE, below.mark(ONE));
        assertThat(below.status(ONE).online()).isTrue();
        PlayerHealth.Mark item = below.mark(ONE);
        reading.addAndGet(1_000_000_000L);
        below.hardFailure(ONE, below.mark(ONE));
        below.reachable(ONE, item);
        assertThat(below.status(ONE).online()).isFalse();
        reading.addAndGet(1_000_000_000L);
        below.reachable(ONE, below.mark(ONE));
        assertThat(below.status(ONE).online()).isTrue();
    }

    @Test
    void aLaterSignDoesNotWidenWhatTheFirstOneVoided() {
        unwired();
        PlayerHealth.Mark first = health.mark(ONE);
        health.signOfLife(ONE);
        assertThat(health.hardFailure(ONE, first)).isFalse();
        PlayerHealth.Mark second = health.mark(ONE);
        health.signOfLife(ONE);
        assertThat(health.hardFailure(ONE, first)).isFalse();
        assertThat(health.hardFailure(ONE, second)).isTrue();
    }

    @Test
    void aMarkTakenBeforeAPlayerWasTrackedNeverCounts() {
        PlayerHealth.Mark before = health.mark(ONE);
        health.track(ONE);
        // Nothing has been heard yet, so only the player the mark is of tells the two apart.
        assertThat(health.hardFailure(ONE, before)).isFalse();
        health.reachable(ONE, health.mark(ONE));
        assertThat(health.hardFailure(ONE, before)).isFalse();
        assertThat(health.silent(ONE, before)).isFalse();
        assertThat(health.silent(ONE, before)).isFalse();
        assertThat(online()).isTrue();
        health.hardFailure(ONE, health.mark(ONE));
        health.reachable(ONE, before);
        assertThat(online()).isFalse();
    }
}
