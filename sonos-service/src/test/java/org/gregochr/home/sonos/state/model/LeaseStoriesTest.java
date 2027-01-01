package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.room.RoomState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * ADR-0045, "a later event" under a lease that has ended: one the service takes counts a loss; a duplicate, which it
 * drops before it looks at the lease, counts none.
 */
// a story that spins must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LeaseStoriesTest {

    @Test
    void aDuplicateUnderAnEndedLeaseCountsNoLoss() {
        Run run = underAnEndedLease(true, new AtomicReference<>());
        assertThat(run.fault).isNull();
        assertThat(unknownMembers(run)).doesNotContain("volume");
    }

    @Test
    void aNewEventUnderAnEndedLeaseIsStillALoss() {
        AtomicReference<String> counted = new AtomicReference<>();
        Run run = underAnEndedLease(false, counted);
        assertThat(run.fault).isNull();
        assertThat(counted.get()).isEqualTo("arrived under an ended lease");
    }

    /**
     * The wall clock past every lease and back again, before any sweep, with one NOTIFY arriving in between: either the
     * last one a second time, with a newer one following once the clock is back, or a new one. {@code counted} is
     * given what the model has the source lost for as soon as that NOTIFY has arrived.
     */
    private static Run underAnEndedLease(boolean duplicate, AtomicReference<String> counted) {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker speaker = world.speaker(run.anchor());
            speaker.volume = 20;
            world.changed(speaker, Oracle.Svc.RC, false);
            World.Notify taken = world.wire.getLast();
            run.deliverAll();
            run.drain();
            run.judge.judge(false);
            world.log("story: the wall clock past every lease");
            run.loop.wall.step(Loop.PAST_A_LEASE);
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            run.oracle.wallStepped();
            if (duplicate) {
                world.log("story: the last NOTIFY arrives a second time");
                world.wire.add(taken);
            } else {
                speaker.volume = 30;
                world.changed(speaker, Oracle.Svc.RC, false);
            }
            run.deliverAll();
            counted.set(run.oracle.source(Oracle.Svc.RC, speaker.number).lossWhy);
            run.drain();
            run.expect(run.loop.wall.back(), "the step is put back");
            run.oracle.clocksPutBack();
            if (duplicate) {
                speaker.volume = 30;
                world.changed(speaker, Oracle.Svc.RC, false);
                run.deliverAll();
                run.drain();
            }
            run.judge.judge(false);
            // the doubt of a step put back is over, and no full read of the source has come yet
            run.pass(90, false);
        });
    }

    private static List<String> unknownMembers(Run run) {
        return ((RoomState) run.published("rooms/" + World.roomKey(run.anchor()))).unknown().names();
    }
}
