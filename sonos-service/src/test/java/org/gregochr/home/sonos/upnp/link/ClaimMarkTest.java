package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Set;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeSpeaker.Held;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reply;
import org.gregochr.home.sonos.testing.FakeSpeaker.Reset;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * A real check is ordered by its claim, however long the executor keeps it before it runs: what is heard from the
 * player in between outdates or voids its failures, and another check is asked for. The checks wait on an executor
 * of the test's own until it runs them; their calls are made on the test's thread.
 */
class ClaimMarkTest {

    private final LinkRig rig = new LinkRig(1);
    private final ManualScheduler scheduler = new ManualScheduler(rig.clock);
    private final CheckExecutor waiting = new CheckExecutor();
    private final PlayerId one = rig.player(1);

    @AfterEach
    void stop() {
        rig.close();
    }

    /** An online player with its checks wired, and one of them claimed but not yet run. */
    private void claimed(Duration callLimit) {
        rig.health.reachable(one, rig.health.mark(one));
        SpeakerCheck check = new SpeakerCheck(rig.transport, rig.cache, rig.health, rig.told, key -> { },
            Runnable::run, () -> Deadline.after(rig.ticker, callLimit));
        SpeakerChecks<SpeakerCheck.Found> checks = new SpeakerChecks<>(rig.ticker, scheduler, waiting,
            rig.health::tracks, rig.health::mark, check);
        rig.health.watch(checks);
        waiting.hold();
        checks.ask(one);
    }

    private void every(Reply reply) {
        for (String action : new String[] {"GetTransportInfo", "GetVolume", "GetMute"}) {
            rig.speaker(1).always(action, reply);
        }
    }

    private boolean online() {
        return rig.health.status(one).online();
    }

    @Test
    void anAnswerBetweenClaimAndRunOutdatesARefusedConnection() {
        claimed(TestPatience.SOCKET);
        rig.health.answered(one, rig.health.mark(one));
        every(new Reset());

        waiting.runOne();

        assertThat(online()).isTrue();
        scheduler.advance(SpeakerChecks.SPACING);
        assertThat(waiting.waiting()).isEqualTo(1);
    }

    @Test
    void anAnswerBetweenClaimAndRunOutdatesASilence() {
        claimed(Duration.ofSeconds(1));
        rig.health.answered(one, rig.health.mark(one));
        every(new Held(rig.speaker(1).gate(), new Reset()));
        waiting.runOne();
        scheduler.advance(SpeakerChecks.SPACING);
        assertThat(waiting.waiting()).isEqualTo(1);

        // The check asked for is silent too: it is the first that counts, so the player is still online.
        waiting.runOne();

        assertThat(online()).isTrue();
    }

    @Test
    void aSignOfLifeBetweenClaimAndRunVoidsARefusedConnectionOnce() {
        claimed(TestPatience.SOCKET);
        rig.health.signOfLife(one);
        every(new Reset());

        waiting.runOne();

        assertThat(online()).isTrue();
        assertThat(waiting.waiting()).isEqualTo(1);
        // Claimed after the sign, so what it finds counts.
        waiting.runOne();
        assertThat(online()).isFalse();
    }

    @Test
    void aPlayerForgottenAndTrackedAgainBetweenClaimAndRunIsNotJudgedByTheCheck() {
        claimed(TestPatience.SOCKET);
        rig.health.retain(Set.of());
        rig.health.track(one);
        rig.health.reachable(one, rig.health.mark(one));
        every(new Reset());

        waiting.runOne();

        assertThat(online()).isTrue();
    }

    @Test
    void aCheckThatHadAnAnswerOfItsOwnAsksForNoOtherThoughACallOfItTimedOut() {
        claimed(Duration.ofSeconds(1));
        rig.speaker(1).always("GetVolume", new Held(rig.speaker(1).gate(), new Reset()));

        waiting.runOne();

        scheduler.advance(SpeakerChecks.SPACING);
        assertThat(waiting.waiting()).isZero();
        assertThat(online()).isTrue();
    }
}
