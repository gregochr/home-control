package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;

/**
 * What the listener hub's full queue loses of the grouping. The drop is ordered by hand: the hub holds nothing for
 * the one change, so it is as old as the hub and no matter of what is unknown.
 */
class HubDropStories {

    /**
     * The hub's full queue drops the change of the grouping that names a speaker back, and no speaker answers from
     * then on. The cache holds the new grouping and health was never told of it: the speaker is checked for ever and
     * what the checks find is thrown away. Red on 430bd171.
     */
    @Test
    void aSpeakerNamedBackByADroppedChangeAndSilentSinceIsSaidToBeOffline() {
        Run run = aSpeakerComesBackInADroppedChange(false);
        assertThat(run.fault).isNull();
    }

    /** The same, and it answers again: the next search reads the grouping from it, and health follows. Green. */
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
            run.expect(run.service.link.transport().status(Wiring.id(comes.number)).reachable().said(),
                "a speaker the grouping names is said to be reachable or not");
        });
    }
}
