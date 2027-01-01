package org.gregochr.home.sonos.state.model;

import java.util.concurrent.TimeUnit;
import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.Group;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * ADR-0045, "A search's failed read says nothing": what makes that safe is that the grouping's age stays bounded by
 * the periodic read, however long a search goes on failing.
 */
// a story that spins must fail the run, not hang it
@Timeout(value = 120, unit = TimeUnit.SECONDS, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class SearchStoriesTest {

    /** The sweep's period and the time of one read. */
    private static final int PERIOD_AND_A_READ = 305;

    @Test
    void theGroupingIsNeverOlderThanAPeriodAndAReadWhileEverySearchFails() {
        Run run = searchFailsForEver();
        assertThat(run.fault).isNull();
    }

    static Run searchFailsForEver() {
        return Run.story(5, run -> {
            World world = run.world();
            run.pass(700, false);
            run.expect(!run.oracle.eventing, "eventing was off");
            world.log("story: nobody answers, so a search starts; then they answer all but the search");
            world.searchesFail = true;
            world.speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            run.pass(400, false);
            world.speakers.forEach(speaker -> speaker.mode = World.Mode.OK);
            run.pass(700, false);
            for (int turn = 0; turn < 8; turn++) {
                run.pass(37 + 41 * turn, false);
                int leader = turn % 2 == 0 ? 1 : 2;
                int failed = world.searchesFailed;
                world.log("story: speaker 2 is now led by " + leader);
                world.speaker(2).leader = leader;
                world.topologyChanged();
                run.pass(PERIOD_AND_A_READ, false);
                run.expect(run.service.link.transport().topology()
                    .flatMap(topology -> topology.groupOf(Wiring.id(2))).map(Group::coordinator)
                    .filter(Wiring.id(leader)::equals).isPresent(), "the grouping was read within the bound");
                run.expect(world.searchesFailed > failed, "a search failed in the same stretch");
            }
        });
    }
}
