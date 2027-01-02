package org.gregochr.home.sonos.state.model;

import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.sonos.room.HomeState;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * What the listener hub's full queue loses of the grouping. The drop is ordered by hand: the hub holds nothing for
 * the one change, so it is as old as the hub and no matter of what is unknown.
 */
// a story that spins must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class HubDropStoriesTest {

    /**
     * The hub's full queue drops the change of the grouping that names a speaker back, and no speaker answers from
     * then on. Health is never told of it: it stays said neither reachable nor offline, its room stays as published
     * when it left, gone, and the household says it is not sure of its grouping. What is so today; kept for later in
     * docs/BACKLOG.md, "A speaker named back by a dropped grouping".
     */
    @Test
    void aSpeakerNamedBackByADroppedChangeAndSilentSinceStaysUnheardOf() {
        Run run = aSpeakerComesBackInADroppedChange(false);
        assertThat(run.fault).isNull();
    }

    /** The same entry: once it answers again the next search reads the grouping from it, and health follows. */
    @Test
    void aSpeakerNamedBackByADroppedChangeIsFollowedOnceItAnswers() {
        Run run = aSpeakerComesBackInADroppedChange(true);
        assertThat(run.fault).isNull();
    }

    static Run aSpeakerComesBackInADroppedChange(boolean itAnswersAgain) {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            int anchor = run.anchor();
            World.Speaker comes = world.speaker(anchor == 3 ? 2 : 3);
            world.log("story: a speaker leaves the household");
            run.dropFromTopology(comes.number);
            run.drain();
            world.log("story: it is back, and the change that says so finds the hub's queue full");
            run.service.seams.hubCapacity(0);
            comes.listed = true;
            world.topologyChanged();
            run.call(anchor);
            run.ahead();
            run.service.seams.hubCapacity(10_000);
            world.log("story: from now no speaker answers");
            world.speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            run.drain();
            run.pass(700, false);
            if (itAnswersAgain) {
                world.log("story: it alone answers again");
                comes.mode = World.Mode.OK;
                run.pass(700, false);
            }
            boolean said = run.service.link.transport().status(Wiring.id(comes.number)).reachable().said();
            if (itAnswersAgain) {
                run.expect(said, "a speaker that answers again is said to be reachable or not");
            } else {
                run.expect(!said, "a speaker health was never told of is said neither reachable nor offline");
                run.expect(run.published("rooms/" + (comes.number == 2 ? "kitchen" : "office")) instanceof GoneState,
                    "its room stays as published when it left");
                run.expect(((HomeState) run.published("household/home")).unknown().names().contains("playersFound"),
                    "the household says it is not sure of its grouping");
            }
        });
    }
}
