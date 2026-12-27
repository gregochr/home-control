package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;

/**
 * The checks and the health rules together, on a manual clock. A check is scripted: it takes the mark, lets
 * {@code during} happen while it is in flight, then ends as {@code speaker} says, telling health what a real check
 * would ({@code RecoveryCheckTest} covers that a real one does).
 */
abstract class HealthRig {

    static final PlayerId ONE = FakeIds.player(1);
    static final Duration PROBE = Duration.ofSeconds(60);

    enum Speaker {
        ANSWERS, SILENT, UNREACHABLE
    }

    final ManualClock clock = new ManualClock();
    final ManualScheduler scheduler = new ManualScheduler(clock);
    final CheckExecutor executor = new CheckExecutor();
    final List<PlayerId> changes = new ArrayList<>();
    final PlayerHealth health = new PlayerHealth(changes::add, clock.ticker());
    /** When each check started, in seconds since the test began. */
    final List<Long> started = new ArrayList<>();
    final long beginning = clock.ticker().getAsLong();
    int offlines;
    Speaker speaker = Speaker.ANSWERS;
    Runnable during = () -> { };
    final SpeakerChecks<String> checks = new SpeakerChecks<>(clock.ticker(), scheduler, executor,
        health::tracks, this::check);

    String check(PlayerId player, long beganAt) {
        started.add(Duration.ofNanos(clock.ticker().getAsLong() - beginning).toSeconds());
        PlayerHealth.Mark mark = health.mark(player, beganAt);
        Speaker says = speaker;
        during.run();
        switch (says) {
            case ANSWERS -> health.reachable(player, mark);
            case SILENT -> offlines += health.silent(player, mark) ? 1 : 0;
            case UNREACHABLE -> health.hardFailure(player, mark);
        }
        return "checked";
    }

    /** A player that is tracked, wired to the checks, online and past the two minutes of its appearance. */
    void settled() {
        health.watch(checks);
        health.track(ONE);
        health.reachable(ONE, health.mark(ONE));
        advance(600);
        started.clear();
        changes.clear();
    }

    /** A player that is online, with no checks wired up: the test makes each one itself. */
    void unwired() {
        health.track(ONE);
        health.reachable(ONE, health.mark(ONE));
    }

    void advance(long seconds) {
        scheduler.advance(Duration.ofSeconds(seconds));
    }

    boolean online() {
        return health.status(ONE).online();
    }

    /** The probe, once a period, as the link schedules it. */
    void probing() {
        scheduler.scheduleAtFixedRate(() -> checks.periodic(ONE), PROBE, PROBE);
    }

    static CallResult<String> timedOut() {
        return new CallResult.TimedOut<>(Step.PLAY);
    }

    static InetSocketAddress address(int port) {
        return new InetSocketAddress(InetAddress.getLoopbackAddress(), port);
    }
}
