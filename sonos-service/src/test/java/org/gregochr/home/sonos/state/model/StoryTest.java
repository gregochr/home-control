package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.sonos.device.EventService;
import org.junit.jupiter.api.Test;

/** Stories written by hand for faults found by reading, told through the model's own harness. */
class StoryTest {

    /** Eventing is off for this seed. */
    private static final long NO_EVENTS = 5;

    public static void main(String[] args) {
        show("read", aReadAnsweredWhileEveryoneIsKnownToBeGone());
        show("late", theOldAnchorsLateFailure());
        show("offline", aReadAnsweredAfterItsPlayerWentOffline(1));
        show("offline, no events", aReadAnsweredAfterItsPlayerWentOffline(NO_EVENTS));
        for (EventService source : new EventService[] {EventService.RENDERING_CONTROL, EventService.AV_TRANSPORT}) {
            show("g " + source, aReadOfAnOfflinePlayerEveryAnswerOlderThanAFailedCheck(1, source));
        }
        show("h", aFirstEventThatArrivesAfterItsPlayerWentOffline(1));
        show("d", theAnchorChangesWhileTheFavouritesRetryWaits(false));
        show("d dropped", theAnchorChangesWhileTheFavouritesRetryWaits(true));
        show("g grouping", aGroupingReadWithNobodyLeftToReadFrom(1));
        show("m1", aPlayerStopsAnswering(1));
        show("m1 no events", aPlayerStopsAnswering(NO_EVENTS));
        show("between", aReportBetweenTheStatusAndTheLoss(1));
        show("member", aMemberGoes(1));
        show("member no events", aMemberGoes(NO_EVENTS));
        show("nobody", everyoneRefusesAfterTheFirstRead());
        show("e", leftDuringItsRead());
        for (How how : How.values()) {
            show("f " + how, anchorFailsBeforeItsTurn(how));
        }
        System.exit(0);
    }

    private static void show(String name, Run run) {
        System.out.println("STORY " + name + (run.fault == null ? " no fault" : " " + run.fault.kind() + ": "
            + run.fault.detail()));
        run.log().forEach(line -> System.out.println("   " + line));
    }

    @Test
    void aReadBegunBeforeAPlayerLeftMakesNothingKnownWhenItComesBack() {
        assertThat(leftDuringItsRead().fault).isNull();
    }

    /**
     * Seeds 334 (aimed e and f) and 491 (aimed e) have this shape: no player was ever usable, so none was the last to
     * stop being, and the grouping was stood by for good. Red until "nobody left" is also reached from there.
     */
    @Test
    void aGroupingReadFromAPlayerNeverUsableIsNotKnownForGood() {
        assertThat(everyoneRefusesAfterTheFirstRead().fault).isNull();
    }

    @Test
    void theAnchorFailingBeforeItsTurnLeavesTheOtherToBeRead() {
        for (How how : How.values()) {
            assertThat(anchorFailsBeforeItsTurn(how).fault).as("%s", how).isNull();
        }
    }

    /**
     * Known fault (c): the old anchor's failed read is found to count, the new anchor is read, and only then is the
     * loss counted. Red on 8a8fdaa5, where nothing asks the new anchor again.
     */
    @Test
    void aLateFailureOfTheOldAnchorIsMadeUpFor() {
        assertThat(theOldAnchorsLateFailure().fault).isNull();
    }

    static Run theOldAnchorsLateFailure() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker old = world.speaker(run.anchor());
            AtomicBoolean once = new AtomicBoolean();
            run.seams().whereALossIsDecided(() -> {
                if (!once.compareAndSet(false, true)) {
                    return;
                }
                world.log("story: p" + old.number + "'s failure found to count; now it goes, and another is read");
                old.mode = World.Mode.REFUSED;
                run.checkAlone(old.number);
                run.pass(5, false);
                // the new anchor's first event is in, and the read it asks for is done, before the loss is counted
                run.deliverAll();
                run.pass(5, false);
                world.log("story: the anchor is p" + run.anchor() + ", " + run.published("household/home"));
            });
            old.failTopology = 1;
            run.call(old.number);
            run.pass(1, false);
            world.log("story: after it " + run.published("household/home"));
            run.pass(60, false);
            world.log("story: a minute on " + run.published("household/home"));
            run.expect(once.get(), "the old anchor's failure was found to count");
        });
    }

    /**
     * A player goes offline while the answers of a read of it are on the way: the read restores nothing of it, with
     * eventing on or off (a read restores a player's own source only if the player is usable once the answers are
     * in). This order does not reach known fault (g), which needs every answer of a read begun once the player is offline to
     * be older than a failed check.
     */
    @Test
    void aReadAnsweredAfterItsPlayerWentOfflineRestoresNothing() {
        assertThat(aReadAnsweredAfterItsPlayerWentOffline(1).fault).isNull();
        assertThat(aReadAnsweredAfterItsPlayerWentOffline(NO_EVENTS).fault).isNull();
    }

    static Run aReadAnsweredAfterItsPlayerWentOffline(long seed) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker gone = world.speaker(run.anchor() == 3 ? 2 : 3);
            AtomicBoolean once = new AtomicBoolean();
            run.at(where -> {
                if (where.equals("answered GetPositionInfo " + gone.number) && once.compareAndSet(false, true)) {
                    world.log("story: p" + gone.number + " goes while its answer is on the way");
                    gone.mode = World.Mode.REFUSED;
                    run.checkAlone(gone.number);
                    world.log("story: offline=" + !run.reachable(gone.number));
                }
            });
            run.read(gone.number, EventService.AV_TRANSPORT);
            run.pass(1, false);
            world.log("story: then " + run.published("rooms/" + World.roomKey(gone.number)));
            run.expect(once.get() && !run.reachable(gone.number), "the player went while its answer was on the way");
        });
    }

    /**
     * Known fault (g), red on 72eb4910: with eventing on, a read begun once its player is offline, a check failing
     * while each of its calls is out, so that no answer makes the player usable and no loss is counted under it. It
     * needs three calls each older than a failed check, which the random runs do not reach.
     */
    @Test
    void aReadOfAnOfflinePlayerRestoresNothingWhenNoAnswerMakesItUsable() {
        assertThat(aReadOfAnOfflinePlayerEveryAnswerOlderThanAFailedCheck(1, EventService.RENDERING_CONTROL).fault)
            .isNull();
        assertThat(aReadOfAnOfflinePlayerEveryAnswerOlderThanAFailedCheck(1, EventService.AV_TRANSPORT).fault)
            .isNull();
    }

    static Run aReadOfAnOfflinePlayerEveryAnswerOlderThanAFailedCheck(long seed, EventService source) {
        Run.heldCalls = Duration.ofMinutes(10);
        try {
            return heldThroughChecks(seed, source);
        } finally {
            Run.heldCalls = null;
        }
    }

    private static Run heldThroughChecks(long seed, EventService source) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker gone = world.speaker(run.anchor() == 3 ? 2 : 3);
            gone.mode = World.Mode.REFUSED;
            run.checkAlone(gone.number);
            world.log("story: p" + gone.number + " offline=" + !run.reachable(gone.number));
            List<String> calls = source == EventService.RENDERING_CONTROL
                ? List.of("GetVolume", "GetMute", "GetOutputFixed")
                : List.of("GetTransportInfo", "GetMediaInfo", "GetPositionInfo");
            AtomicInteger next = new AtomicInteger();
            AtomicBoolean checking = new AtomicBoolean();
            run.at(where -> {
                int call = next.get();
                if (!checking.get() && call < calls.size()
                        && where.equals("sent " + calls.get(call) + " " + gone.number)) {
                    checking.set(true);
                    gone.mode = World.Mode.REFUSED;
                    // sent after this call was, and failed: the answer to come is older than it
                    run.pass(90, false);
                    world.log("story: during " + calls.get(call) + " offline=" + !run.reachable(gone.number));
                    checking.set(false);
                    // this call is answered; after the last, the player goes on failing
                    gone.mode = World.Mode.OK;
                    next.incrementAndGet();
                } else if (next.get() == calls.size()
                        && where.equals("answered " + calls.getLast() + " " + gone.number)) {
                    gone.mode = World.Mode.REFUSED;
                }
            });
            gone.mode = World.Mode.OK;
            run.read(gone.number, source);
            run.pass(1, false);
            world.log("story: then offline=" + !run.reachable(gone.number) + " calls held=" + next.get() + " "
                + run.published("rooms/" + World.roomKey(gone.number)));
            run.expect(next.get() == calls.size(), "every call of the read was held through a failed check");
        });
    }

    /** Known fault (h), red on 72eb4910 and 821d41a4: a first event of a player that is not usable restores. */
    @Test
    void aFirstEventOfAPlayerThatIsNotUsableRestoresNothing() {
        assertThat(aFirstEventThatArrivesAfterItsPlayerWentOffline(1).fault).isNull();
    }

    static Run aFirstEventThatArrivesAfterItsPlayerWentOffline(long seed) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker gone = world.speaker(run.anchor() == 3 ? 2 : 3);
            gone.boot++;
            gone.subs.clear();
            world.topologyChanged();
            run.deliverAll();
            run.oneByOne(120, () -> world.wire.stream().filter(n -> n.seq() == 0 && n.key().player() == gone.number
                && (n.key().svc() == Oracle.Svc.AV || n.key().svc() == Oracle.Svc.RC)).count() == 2);
            // held on their way until the player is offline
            List<World.Notify> held = List.copyOf(world.wire);
            world.wire.clear();
            world.log("story: p" + gone.number + " is subscribed afresh, its first events on their way: "
                + held.size());
            gone.mode = World.Mode.REFUSED;
            run.pass(60, false);
            world.log("story: offline=" + !run.reachable(gone.number));
            run.expect(held.size() >= 2 && !run.reachable(gone.number), "first events held until it was offline");
            world.wire.addAll(held);
            run.deliverAll();
            run.pass(0, false);
            world.log("story: then " + run.published("rooms/" + World.roomKey(gone.number)));
        });
    }

    /** Known fault (d): without events, the favourites' retry is lost when the anchor changes. Red on ccffd87f. */
    @Test
    void theFavouritesAreAskedOfTheNewAnchorWhenTheOldOneGoesWhileARetryWaits() {
        assertThat(theAnchorChangesWhileTheFavouritesRetryWaits(false).fault).isNull();
        assertThat(theAnchorChangesWhileTheFavouritesRetryWaits(true).fault).isNull();
    }

    static Run theAnchorChangesWhileTheFavouritesRetryWaits(boolean leaves) {
        return Run.story(NO_EVENTS, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker old = world.speaker(run.anchor());
            old.failBrowse = 1;
            run.oneByOne(700, () -> old.failBrowse == 0);
            run.ahead();
            run.expect(old.failBrowse == 0, "the anchor's browse failed");
            world.log("story: p" + old.number + "'s browse failed; before it is asked again the player goes");
            if (leaves) {
                run.dropFromTopology(old.number);
            } else {
                old.mode = World.Mode.REFUSED;
                run.checkAlone(old.number);
            }
            run.pass(1, false);
            world.log("story: the anchor is p" + run.anchor() + ", " + run.published("household/home"));
            run.expect(run.anchor() != null && run.anchor() != old.number, "the anchor changed");
            for (int seconds : new int[] {5, 30, 60}) {
                run.pass(seconds, true);
                world.log("story: " + seconds + " s on " + run.published("household/home") + " "
                    + run.published("rooms/" + World.roomKey(run.anchor())));
            }
        });
    }

    /** The grouping is read once nobody is left to read it from again. */
    @Test
    void aGroupingReadWithNobodyLeftToReadFromRestoresNothing() {
        assertThat(aGroupingReadWithNobodyLeftToReadFrom(1).fault).isNull();
    }

    /** Everyone goes, and comes back answering nothing but who they are and how they are grouped. */
    @Test
    void aReadAnsweredWhileEveryoneIsKnownToBeGoneMakesNoRoomKnown() {
        assertThat(aReadAnsweredWhileEveryoneIsKnownToBeGone().fault).isNull();
    }

    static Run aGroupingReadWithNobodyLeftToReadFrom(long seed) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            world.speakers.forEach(speaker -> speaker.mode = World.Mode.REFUSED);
            run.pass(700, false);
            world.log("story: nobody, " + run.published("household/home"));
            int asked = 1;
            AtomicBoolean once = new AtomicBoolean();
            run.at(where -> {
                if (where.equals("sent GetZoneGroupState " + asked) && once.compareAndSet(false, true)) {
                    world.speaker(asked).mode = World.Mode.REFUSED;
                    run.checkAlone(asked);
                    world.speaker(asked).mode = World.Mode.OK;
                }
            });
            world.speaker(asked).mode = World.Mode.OK;
            run.read(asked, EventService.ZONE_GROUP_TOPOLOGY);
            world.speaker(asked).mode = World.Mode.REFUSED;
            run.pass(1, false);
            world.log("story: then offline=" + !run.reachable(asked) + " " + run.published("household/home"));
            run.expect(once.get(), "the grouping was asked with nobody left");
        });
    }

    /** The review's M1: the model holds the service to the world's word on a player's health, not to its own. */
    @Test
    void aPlayerThatStopsAnsweringIsHeldToBeGoneInTime() {
        for (long seed : new long[] {1, NO_EVENTS}) {
            assertThat(aPlayerStopsAnswering(seed).fault).as("seed %d", seed).isNull();
        }
    }

    static Run aPlayerStopsAnswering(long seed) {
        return Run.story(seed, run -> {
            run.pass(700, false);
            run.world().speaker(2).mode = World.Mode.REFUSED;
            run.pass(1, false);
            run.world().log("story: told, offline=" + !run.reachable(2));
            run.pass(600, true);
            run.expect(!run.reachable(2), "the player is held to be offline");
        });
    }

    /**
     * A room in another's group goes, the household's two sources being read from a third player or from the
     * coordinator, so that the grouping stays heard: the room stands by none of what the group plays.
     */
    @Test
    void aRoomThatGoesStandsByNothingItsGroupPlays() {
        assertThat(aMemberGoes(1).fault).isNull();
        assertThat(aMemberGoes(NO_EVENTS).fault).isNull();
    }

    static Run aMemberGoes(long seed) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            int anchor = run.anchor() == null ? 1 : run.anchor();
            World.Speaker member = world.speaker(anchor == 3 ? 2 : 3);
            World.Speaker coordinator = world.speaker(anchor);
            member.leader = coordinator.number;
            world.topologyChanged();
            world.changed(member, Oracle.Svc.AV, true);
            run.pass(700, true);
            String room = "rooms/" + World.roomKey(member.number);
            world.log("story: anchor p" + run.anchor() + ", p" + member.number + " grouped " + run.published(room));
            member.mode = World.Mode.REFUSED;
            run.checkAlone(member.number);
            run.pass(1, false);
            world.log("story: then " + run.published(room));
            run.pass(600, false);
            world.log("story: later, anchor p" + run.anchor() + " " + run.published(room));
            run.expect(!run.reachable(member.number), "the member went");
        });
    }

    /**
     * A room goes offline while the favourites are being read: the read's thread publishes with the health as it is,
     * before the hub has told the loss of the room's sources.
     */
    @Test
    void aReportMadeBetweenAPlayerGoingAndItsLossBeingToldStandsByNothing() {
        assertThat(aReportBetweenTheStatusAndTheLoss(1).fault).isNull();
    }

    static Run aReportBetweenTheStatusAndTheLoss(long seed) {
        return Run.story(seed, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker gone = world.speaker(run.anchor() == 3 ? 2 : 3);
            AtomicBoolean once = new AtomicBoolean();
            run.at(where -> {
                if (where.startsWith("answered Browse") && once.compareAndSet(false, true)) {
                    world.log("story: p" + gone.number + " goes while the favourites are read");
                    gone.mode = World.Mode.REFUSED;
                    run.checkAlone(gone.number);
                }
            });
            run.pass(700, false);
            world.log("story: then " + run.published("rooms/" + World.roomKey(gone.number)));
            run.expect(once.get() && !run.reachable(gone.number), "the player went while the favourites were read");
        });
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
                    run.world().speakers.forEach(speaker -> speaker.mode = answers ? World.Mode.OK : World.Mode.REFUSED);
                }
            });
            run.world().speakers.forEach(speaker -> speaker.mode = World.Mode.OK);
            for (int minutes = 1; minutes <= 60; minutes *= 4) {
                run.pass(minutes * 60, false);
                run.world().log("story: " + run.published("rooms/lounge"));
            }
        });
    }

    private static Run leftDuringItsRead() {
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
    private enum How { OWN_CALL, CHECK_ALONE, TOPOLOGY_DROPS_IT }

    private static Run anchorFailsBeforeItsTurn(How how) {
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
