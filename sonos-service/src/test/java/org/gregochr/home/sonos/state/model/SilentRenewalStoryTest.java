package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.concurrent.atomic.AtomicBoolean;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.RoomState;
import org.junit.jupiter.api.Test;

/** docs/BACKLOG.md, "A silent subscription renewed before its first-event check is held as live": as it is today. */
class SilentRenewalStoryTest {

    @Test
    void aSilentSubscriptionRenewedBeforeItsFirstEventCheckIsStoodBy() {
        Run run = renewedBeforeTheCheck();
        assertThat(run.fault).isNull();
        RoomState said = (RoomState) run.published("rooms/" + World.roomKey(3));
        // the day this is mended the playback is named unknown here, and the story and its allowance go
        assertThat(said.unknown().names()).doesNotContain("playback");
    }

    static Run renewedBeforeTheCheck() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker speaker = world.speaker(3);
            speaker.answers.computeIfAbsent(Oracle.Svc.AV, svc -> new ArrayDeque<>()).add(World.Gena.MUTE);
            speaker.boot++;
            world.topologyChanged();
            run.pass(2, false);
            world.log("story: p3's new subscription sends nothing; the clock is put past its lease");
            run.loop.wall.step(Loop.PAST_A_LEASE);
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            run.oracle.wallStepped();
            AtomicBoolean once = new AtomicBoolean();
            run.at(where -> {
                if (where.equals("renewal sent " + new Oracle.Key(3, Oracle.Svc.AV))
                        && once.compareAndSet(false, true)) {
                    world.log("story: its renewal is out when the first-event check falls due");
                    run.loop.advance(Duration.ofSeconds(11));
                    run.ahead();
                }
            });
            run.seams().renewNow(Wiring.id(3), EventService.AV_TRANSPORT);
            run.pass(1, false);
            run.expect(once.get(), "the subscription was renewed");
            world.log("story: p3 is paused, which the subscription does not say; a sweep reads it");
            speaker.playing = false;
            run.pass(301, false);
        });
    }
}
