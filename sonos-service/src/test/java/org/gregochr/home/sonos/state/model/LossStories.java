package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.junit.jupiter.api.Test;

/** A loss counted and not yet told, or told late: nothing it covers may be stood by. */
class LossStories {

    /**
     * Known fault (i): a ContentDirectory loss is counted while the favourites are being browsed, and the browse ends
     * before the hub has told the loss. Red on 64199f9b: the new list is stood by.
     */
    @Test
    void aListBrowsedAcrossAGapIsNotStoodBy() {
        assertThat(aGapWhileTheFavouritesAreBrowsed().fault).isNull();
    }

    /**
     * Known fault (j): a loss of the list is counted, a browse begun after the count makes up for it, and only then is
     * the loss told. Red on c7d332b0: the changed favourite is stood by.
     */
    @Test
    void aListBrowsedBeforeItsLossIsToldIsNotStoodBy() {
        assertThat(aBrowseAheadOfTheTelling().fault).isNull();
    }

    static Run aBrowseAheadOfTheTelling() {
        return Run.story(1, run -> {
            World world = run.world();
            world.secondFavourite = false;
            run.pass(700, false);
            World.Speaker anchor = world.speaker(run.anchor());
            World.Speaker playing = world.speaker(anchor.number == 1 ? 2 : 1);
            playing.media = World.Media.QUEUE_FAV;
            world.changed(playing, Oracle.Svc.AV, true);
            run.pass(700, false);
            world.secondFavourite = true;
            world.log("story: an event of the list is missed; the list is browsed before the listeners are told");
            gap(world, anchor, Oracle.Svc.CD);
            run.service.favourites.request();
            aheadOfTheListeners(run);
            run.pass(60, false);
        });
    }

    /**
     * The same window for the grouping: the count of players found is read, and a browse's report says it, before the
     * loss is told. Red on c7d332b0.
     */
    @Test
    void aGroupingReadBeforeItsLossIsToldIsNotStoodBy() {
        AtomicReference<HomeState> was = new AtomicReference<>();
        AtomicReference<HomeState> said = new AtomicReference<>();
        aGroupingReadAheadOfTheTelling(was, said);
        assertThat(said.get().unknown().names().contains("playersFound")
            || said.get().playersFound() == was.get().playersFound())
            .as("playersFound was %s and is said as known to be %s", was.get().playersFound(),
                said.get().playersFound())
            .isTrue();
    }

    static Run aGroupingReadAheadOfTheTelling(AtomicReference<HomeState> was, AtomicReference<HomeState> said) {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            was.set((HomeState) run.published("household/home"));
            World.Speaker anchor = world.speaker(run.anchor());
            world.speaker(anchor.number == 1 ? 2 : 1).listed = false;
            world.log("story: a player leaves and the event of it is missed; all is read before the telling");
            gap(world, anchor, Oracle.Svc.ZGT);
            aheadOfTheListeners(run);
            run.service.favourites.request();
            aheadOfTheListeners(run);
            said.set((HomeState) run.published("household/home"));
            run.pass(60, false);
        });
    }

    /**
     * Known fault (k): a first event is applied after its subscription's lease has ended and before the sweep notices
     * (the host slept, or the wall clock was put forward). It restores nothing. Red on bc7e4915.
     */
    @Test
    void aFirstEventAppliedAfterItsLeaseHasEndedRestoresNothing() {
        assertThat(aFirstEventAfterTheLease(true, false).fault).isNull();
        assertThat(aFirstEventAfterTheLease(false, false).fault).isNull();
    }

    /**
     * The second half of (k): a grouping read after the lease has ended brings a changed grouping, which is not to be
     * stood by.
     */
    @Test
    void aGroupingReadAfterTheLeaseStandsByNoChange() {
        assertThat(aFirstEventAfterTheLease(true, true).fault).isNull();
        assertThat(aFirstEventAfterTheLease(false, true).fault).isNull();
    }

    static Run aFirstEventAfterTheLease(boolean slept, boolean regrouped) {
        return Run.story(1, run -> {
            run.pass(700, false);
            World world = run.world();
            world.log("story: restarted, subscribed, and the first events still on their way");
            run.restart();
            // every grant is in before the clocks move, in whatever order the service asks for them
            for (int i = 0; i < 5; i++) {
                run.elapse(Duration.ofSeconds(1), false);
                run.drain();
            }
            assertThat(world.wire).anyMatch(n -> n.key().svc() == Oracle.Svc.ZGT);
            // what is stood by before the clocks move is what may stay so until a probe
            run.judge.judge(false);
            if (slept) {
                run.loop.suspend(Loop.PAST_A_LEASE);
            } else {
                run.loop.wall.step(Loop.PAST_A_LEASE);
            }
            world.streaks().clear();
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            world.log("story: the leases have ended; the events arrive before the next probe, the grouping's first");
            if (regrouped) {
                World.Speaker member = world.speaker(2);
                member.leader = 1;
            }
            // the grouping is read on purpose, not only if a first event happens to be held
            world.topologyChanged();
            // the grouping's first, so that its read is made before anything else is heard; then the rest, each in
            // one order whatever order the service subscribed in
            deliverInOrder(world, n -> n.key().svc() == Oracle.Svc.ZGT);
            run.drain();
            run.judge.judge(false);
            deliverInOrder(world, n -> true);
            run.drain();
            run.judge.judge(false);
        });
    }

    /**
     * Known fault (m): the wall clock goes past a lease, a read counts the loss, and the clock is put back before any
     * probe. The grouping is known again within seconds. Red on 7aec21e4.
     */
    @Test
    void aClockPutBackLeavesNoLossStanding() {
        Run run = aClockPutForwardAndBack();
        assertThat(run.fault).isNull();
        assertThat(unknownMembers(run.published("rooms/lounge"))).doesNotContain("coordinator", "members");
    }

    static Run aClockPutForwardAndBack() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            run.judge.judge(false);
            world.log("story: the wall clock past every lease, a read of the grouping, and the clock back again");
            run.loop.wall.step(Loop.PAST_A_LEASE);
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            run.call(run.anchor());
            run.drain();
            run.loop.wall.back();
            run.oracle.clocksPutBack();
            run.pass(10, false);
        });
    }

    /**
     * Known fault (o): the lease has ended, an event of the favourites arrives, and the wall clock is put back before
     * any sweep. The list is known again within seconds. Red on 790538a8.
     */
    @Test
    void aListEventAfterTheLeaseWithTheClockPutBackLeavesNoLossStanding() {
        Run run = aListEventWithTheClockPutForwardAndBack();
        assertThat(run.fault).isNull();
        assertThat(((HomeState) run.published("household/home")).unknown().names()).doesNotContain("unresolved");
        assertThat(unknownMembers(run.published("rooms/lounge"))).doesNotContain("favourite");
    }

    static Run aListEventWithTheClockPutForwardAndBack() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            run.judge.judge(false);
            world.log("story: the wall clock past every lease, an event of the list, and the clock back again");
            run.loop.wall.step(Loop.PAST_A_LEASE);
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            world.secondFavourite = !world.secondFavourite;
            world.speakers.forEach(speaker -> world.changed(speaker, Oracle.Svc.CD, true));
            run.deliverAll();
            run.drain();
            run.loop.wall.back();
            run.oracle.clocksPutBack();
            run.pass(10, false);
        });
    }

    /**
     * Known fault (q): with eventing off a join works and the command's read that confirms it fails. The grouping is
     * not stood by. Red on 503e87e0.
     */
    @Test
    void aFailedConfirmingReadWithEventingOffLeavesTheGroupingUnknown() {
        Run run = aJoinWhoseConfirmingReadFails(World.Mode.REFUSED);
        assertThat(run.fault).isNull();
        assertThat(unknownMembers(run.published("rooms/lounge"))).contains("coordinator", "members");
    }

    static Run aJoinWhoseConfirmingReadFails(World.Mode how) {
        return Run.story(5, run -> {
            World world = run.world();
            run.pass(700, false);
            run.expect(!run.oracle.eventing, "eventing was off");
            run.judge.judge(false);
            world.log("story: a join works, and the read that is to confirm it fails");
            world.speaker(2).leader = 1;
            world.speaker(1).mode = how;
            CallResult<Topology> read = run.service.link.transport().readTopology(Wiring.id(1),
                Deadline.after(run.loop.clock.ticker(), TestPatience.NETWORK));
            world.speaker(1).mode = World.Mode.OK;
            run.expect(!(read instanceof CallResult.Ok<Topology>), "the confirming read failed");
            run.drain();
            run.judge.judge(false);
        });
    }

    /**
     * Known fault (r): the list's lease is over, its sweep has not run, and the player's own event names a favourite
     * from it: the name is not stood by. Red on 503e87e0.
     */
    @Test
    void aFavouriteOfAListWhoseLeaseIsOverIsNotStoodBy() {
        Run run = anEventWhileTheListsLeaseIsOver();
        assertThat(run.fault).isNull();
    }

    static Run anEventWhileTheListsLeaseIsOver() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker anchor = world.speaker(run.anchor());
            anchor.media = World.Media.RADIO_FAV;
            world.log("story: restarted; the list's lease is a short one");
            // whichever is the anchor after the restart
            world.speakers.forEach(x -> x.answers.computeIfAbsent(Oracle.Svc.CD, svc -> new ArrayDeque<>())
                .add(World.Gena.SHORT));
            run.restart();
            for (int i = 0; i < 5; i++) {
                run.elapse(Duration.ofSeconds(1), false);
                run.drain();
            }
            run.deliverAll();
            run.drain();
            run.judge.judge(false);
            RoomState named = (RoomState) run.published("rooms/" + World.roomKey(anchor.number));
            run.expect(named.favourite() != null && !named.unknown().names().contains("favourite"),
                "the favourite is named and stood by");
            run.loop.wall.step(Duration.ofSeconds(200));
            run.judge.clocksJumped();
            run.oracle.clocksJumped(Duration.ofSeconds(200).toNanos());
            world.streaks().clear();
            world.log("story: the list's lease is over, no other; the player says it is paused");
            anchor.playing = false;
            world.changed(anchor, Oracle.Svc.AV, true);
            run.deliverAll();
            run.drain();
            run.judge.judge(false);
            // of the room the story played: a restart may have made another the anchor
            run.expect(unknownMembers(run.published("rooms/" + World.roomKey(anchor.number))).contains("favourite"),
                "the favourite of a list whose lease is over is not stood by");
        });
    }

    /**
     * A play of this service's that times out though the speaker took it: the title of what it asked for is unknown
     * while that is loaded there. Red on 45631ed8.
     */
    @Test
    void aPlayWithNoOkLeavesTheTitleUnknown() {
        for (World.Play how : new World.Play[] {World.Play.PLAY_TIMED_OUT, World.Play.SET_TIMED_OUT_THOUGH_TAKEN}) {
            Run run = aPlayThatTimedOut(how);
            assertThat(run.fault).as("%s", how).isNull();
            assertThat(unknownMembers(run.published("rooms/" + World.roomKey(run.anchor())))).as("%s", how)
                .contains("streamTitle");
        }
    }

    static Run aPlayThatTimedOut(World.Play how) {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker player = world.speaker(run.anchor());
            run.judge.judge(false);
            player.play = how;
            world.log("story: a stream is played; " + how);
            run.play(player.number, World.PLAYED);
            run.pass(10, false);
        });
    }

    /**
     * Play A times out though taken, play B is refused: A is still loaded and its title is still unknown. Red on
     * 45631ed8.
     */
    @Test
    void aLaterRefusedPlayDoesNotEndTheOneStillOpen() {
        Run run = aPlayThenARefusedOne();
        assertThat(run.fault).isNull();
        assertThat(unknownMembers(run.published("rooms/" + World.roomKey(run.anchor())))).contains("streamTitle");
    }

    static Run aPlayThenARefusedOne() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker player = world.speaker(run.anchor());
            run.judge.judge(false);
            world.log("story: a play is taken and times out, then another is refused");
            player.play = World.Play.PLAY_TIMED_OUT;
            run.play(player.number, World.PLAYED);
            run.pass(10, false);
            player.play = World.Play.REFUSED;
            run.play(player.number, "http://192.0.2.9/other.mp3");
            run.pass(10, false);
        });
    }

    /**
     * New review finding v: what was published as unknown while the clock was ahead stands after it is put back,
     * until something else publishes. A tick is that something. Red on 45631ed8. The event that arrived meanwhile
     * counted a loss, so the queue's source stays unknown until a live event names it (ADR-0045).
     */
    @Test
    void anUnknownPublishedWhileTheClockWasAheadEndsWithATick() {
        assertThat(aClockPutBackWithNothingToPublish().fault).isNull();
    }

    static Run aClockPutBackWithNothingToPublish() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            World.Speaker anchor = world.speaker(run.anchor());
            run.loop.wall.step(Loop.PAST_A_LEASE);
            run.judge.clocksJumped();
            run.oracle.clocksJumped();
            run.oracle.wallStepped();
            world.log("story: the clock is ahead; the player says it is paused; the clock is put back");
            anchor.playing = false;
            world.changed(anchor, Oracle.Svc.AV, true);
            run.deliverAll();
            run.drain();
            run.judge.judge(false);
            run.expect(run.loop.wall.back(), "the step is put back");
            run.oracle.clocksPutBack();
            run.pass(70, true);
            run.expect(unknownMembers(run.published("rooms/" + World.roomKey(anchor.number))).contains("favourite"),
                "what the queue was filled from is not known again with the clock");
            world.log("story: a live event names the queue's source");
            anchor.playing = true;
            world.changed(anchor, Oracle.Svc.AV, true);
            run.deliverAll();
            run.drain();
            run.judge.judge(false);
            run.expect(!unknownMembers(run.published("rooms/" + World.roomKey(anchor.number))).contains("favourite"),
                "a live event that names the source ends it");
        });
    }

    /**
     * New review finding s: with eventing off, a command's grouping read that times out connecting is a failed read
     * like any other. Red on 45631ed8.
     */
    @Test
    void aConfirmingReadThatNeverConnectsLeavesTheGroupingUnknown() {
        Run run = aJoinWhoseConfirmingReadFails(World.Mode.CONNECT_TIMEOUT);
        assertThat(run.fault).isNull();
        assertThat(unknownMembers(run.published("rooms/lounge"))).contains("coordinator", "members");
    }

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

    private static List<String> unknownMembers(Record state) {
        return ((RoomState) state).unknown().names();
    }

    private static void deliverInOrder(World world, Predicate<World.Notify> which) {
        List<World.Notify> first = new ArrayList<>(world.wire.stream().filter(which).toList());
        first.sort(Comparator.comparing((World.Notify n) -> n.key().player()).thenComparing(n -> n.key().svc()));
        List<World.Notify> rest = new ArrayList<>(world.wire.stream().filter(which.negate()).toList());
        world.wire.clear();
        world.wire.addAll(first);
        world.wire.addAll(rest);
        for (int i = first.size(); i > 0; i--) {
            world.deliver(0, false, false);
        }
    }

    /** An event of this subscription is missed: the next one to arrive shows the gap. */
    private static void gap(World world, World.Speaker speaker, Oracle.Svc svc) {
        world.wire.removeIf(n -> n.key().svc() == svc);
        speaker.subs.stream().filter(sub -> sub.svc == svc).forEach(sub -> sub.seq += 3);
        world.changed(speaker, svc, true);
        while (world.wire.stream().anyMatch(n -> n.key().svc() == svc)) {
            world.deliver(0, false, false);
        }
    }

    private static void aheadOfTheListeners(Run run) {
        while (run.loop.runAheadOfTheListeners()) {
            run.world().log("story: ran ahead of the listeners");
        }
    }

    static Run aGapWhileTheFavouritesAreBrowsed() {
        return Run.story(1, run -> {
            World world = run.world();
            world.secondFavourite = false;
            run.pass(700, false);
            World.Speaker anchor = world.speaker(run.anchor());
            World.Speaker playing = world.speaker(anchor.number == 1 ? 2 : 1);
            playing.media = World.Media.QUEUE_FAV;
            world.changed(playing, Oracle.Svc.AV, true);
            run.pass(700, false);
            AtomicBoolean once = new AtomicBoolean();
            run.at(where -> {
                if (where.startsWith("sent Browse") && once.compareAndSet(false, true)) {
                    world.log("story: an event of the list is missed while it is browsed");
                    anchor.subs.stream().filter(sub -> sub.svc == Oracle.Svc.CD).forEach(sub -> sub.seq += 3);
                    world.changed(anchor, Oracle.Svc.CD, true);
                    world.wire.stream().filter(n -> n.key().svc() == Oracle.Svc.CD).toList()
                        .forEach(n -> world.deliver(0, false, false));
                }
            });
            world.secondFavourite = true;
            world.changed(anchor, Oracle.Svc.CD, true);
            world.deliver(0, false, false);
            run.pass(60, false);
        });
    }

    /**
     * Known fault f98, eventing off: a read of the grouping asked of a player is still waiting when the player leaves;
     * it then fails with no call made and counts the grouping as lost, though the anchor has just read it. Red on
     * c7d332b0.
     */
    @Test
    void aDepartedPlayersLateReadDoesNotLoseTheGrouping() {
        AtomicReference<RoomState> said = new AtomicReference<>();
        aDepartedPlayersRead(said);
        assertThat(said.get().unknown().names()).doesNotContain("coordinator", "members");
    }

    static Run aDepartedPlayersRead(AtomicReference<RoomState> said) {
        // seed 5: no address speakers can reach, so eventing is off and the reads are the source
        return Run.story(5, run -> {
            World world = run.world();
            run.pass(700, false);
            int anchor = run.anchor();
            World.Speaker goes = world.speaker(anchor == 1 ? 2 : 1);
            run.drain();
            run.call(goes.number);
            world.log("story: p" + goes.number + " leaves before the read asked of it has run");
            goes.listed = false;
            run.call(anchor);
            while (run.loop.ready() > 1) {
                run.loop.run(1);
            }
            RoomState read = (RoomState) run.published("rooms/" + World.roomKey(anchor));
            run.expect(!read.unknown().names().contains("coordinator"), "the anchor's read made the grouping known");
            world.log("story: the grouping is read without it; now its own read runs");
            run.drain();
            said.set((RoomState) run.published("rooms/" + World.roomKey(anchor)));
            run.expect(!goes.listed && said.get() != null, "the player left");
        });
    }
}
