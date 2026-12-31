package org.gregochr.home.sonos.state.model;

import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

/** Stories of the whole household going and coming back. */
final class HouseholdStories {

    private static final long NO_EVENTS = 5;

    private HouseholdStories() {
    }

    static Run everyoneRefusesAfterTheFirstRead() {
        return Run.story(NO_EVENTS, where -> {
            if (where.startsWith("answered GetZoneGroupState")) {
                Run.starting.world().speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            }
        }, run -> {
            for (int minutes = 1; minutes <= 60; minutes *= 4) {
                run.pass(minutes * 60, false);
                run.world().log("story: " + run.published("rooms/lounge"));
                run.world().log("story: " + run.published("household/home"));
            }
            run.expect(!run.reachable(1) && !run.reachable(2) && !run.reachable(3), "nobody was ever usable");
        });
    }

    static Run aReadAnsweredWhileEveryoneIsKnownToBeGone() {
        return Run.story(NO_EVENTS, run -> {
            run.pass(700, false);
            run.world().speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            run.pass(700, false);
            run.world().log("story: all gone, " + run.published("rooms/lounge"));
            run.expect(!run.reachable(1) && !run.reachable(2) && !run.reachable(3), "everyone was known gone");
            // they are back, and answer who they are and how they are grouped, and nothing else
            run.at(where -> {
                boolean answers = !where.startsWith("sent ") || where.startsWith("sent GetZoneGroupState");
                if (where.startsWith("sent ") || where.startsWith("answered ")) {
                    World.Mode mode = answers ? World.Mode.OK : World.Mode.REFUSED;
                    run.world().speakers.forEach(speaker -> speaker.mode = mode);
                }
            });
            run.world().speakers.forEach(speaker -> speaker.mode = World.Mode.OK);
            for (int minutes = 1; minutes <= 60; minutes *= 4) {
                run.pass(minutes * 60, false);
                run.world().log("story: " + run.published("rooms/lounge"));
            }
        });
    }

    static Run leftDuringItsRead() {
        return Run.story(NO_EVENTS, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker leaver = world.speaker(run.anchor() == 3 ? 2 : 3);
            AtomicBoolean left = new AtomicBoolean();
            run.at(where -> {
                if (where.equals("answered GetOutputFixed " + leaver.number) && left.compareAndSet(false, true)) {
                    world.log("story: p" + leaver.number + " leaves while its rendering is being read");
                    leaver.listed = false;
                    world.topologyChanged();
                    run.pass(301, false);
                }
            });
            run.pass(601, false);
            world.log("story: p" + leaver.number + " comes back and answers no read; left=" + left.get());
            run.at(where -> { });
            leaver.listed = true;
            leaver.boot++;
            leaver.failReads = 1000;
            world.topologyChanged();
            String room = World.roomKey(leaver.number);
            AtomicReference<String> said = new AtomicReference<>("");
            run.oneByOne(601, () -> {
                String now = String.valueOf(run.published("rooms/" + room));
                if (!now.equals(said.get())) {
                    said.set(now);
                    world.log("story: " + room + " said " + now.substring(Math.max(0, now.indexOf("volume="))));
                }
                return false;
            });
            run.expect(left.get(), "the player left while it was read");
        });
    }

    /** How the anchor is taken from between the two turns. */
    enum How { OWN_CALL, CHECK_ALONE, TOPOLOGY_DROPS_IT }

    static Run anchorFailsBeforeItsTurn(How how) {
        return Run.story(NO_EVENTS, run -> {
            World world = run.world();
            run.pass(700, false);
            world.log("story: nobody answers");
            world.speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            run.pass(700, false);
            AtomicReference<Integer> failed = new AtomicReference<>();
            AtomicBoolean together = new AtomicBoolean();
            run.at(where -> {
                // the first told of the two coming back: the anchor then is not the one whose turn it is, and fails
                if (where.equals("heard statusChanged") && together.get() && run.anchor() != null
                        && failed.get() == null) {
                    failed.set(run.anchor());
                    world.log("story: p" + run.anchor() + " is anchor and fails before its own turn");
                    int gone = run.anchor();
                    if (how == How.TOPOLOGY_DROPS_IT) {
                        run.dropFromTopology(gone);
                    } else {
                        world.speaker(gone).mode = World.Mode.REFUSED;
                        if (how == How.CHECK_ALONE) {
                            run.checkAlone(gone);
                        } else {
                            run.call(gone);
                        }
                    }
                    world.log("story: after it the anchor is p" + run.anchor());
                }
            });
            world.log("story: two come back together");
            world.speaker(1).mode = World.Mode.OK;
            world.speaker(2).mode = World.Mode.OK;
            together.set(run.gather(700, () -> run.reachable(1) && run.reachable(2)));
            world.log("story: both heard=" + together.get());
            run.oneByOne(120, () -> false);
            world.log("story: then " + run.stateOf("household/home"));
            run.expect(failed.get() != null && together.get(), "two came back and the anchor failed before its turn");
        });
    }
}
