package org.gregochr.home.sonos.state.model;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.List;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Predicate;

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
     * Known fault (n): the one usable player fails a call while a read of the grouping is under way, so there is no
     * anchor when the read brings a changed grouping. No report says it as known. Red on 7aec21e4.
     */
    @Test
    void aGroupingReadThatOutlivesTheLastAnchorStandsByNothing() {
        Run run = aReadThatOutlivesTheLastAnchor();
        assertThat(run.fault).isNull();
        assertThat(run.history).filteredOn(said -> said.getValue() instanceof RoomState room
                && "lounge".equals(room.coordinator()) && room.members().contains("kitchen")
                && !room.unknown().names().contains("members"))
            .isEmpty();
    }

    static Run aReadThatOutlivesTheLastAnchor() {
        return Run.story(1, run -> {
            World world = run.world();
            run.pass(700, false);
            world.speaker(2).mode = World.Mode.REFUSED;
            world.speaker(3).mode = World.Mode.REFUSED;
            run.pass(700, false);
            run.expect(run.reachable(1) && !run.reachable(2) && !run.reachable(3), "one player was usable");
            AtomicBoolean failed = new AtomicBoolean();
            AtomicBoolean answered = new AtomicBoolean();
            run.at(where -> {
                if (where.equals("sent GetZoneGroupState 1") && failed.compareAndSet(false, true)) {
                    world.log("story: the grouping's read is under way, and another call to its player fails");
                    world.speaker(2).leader = 1;
                    world.speaker(1).mode = World.Mode.REFUSED;
                    run.checkAlone(1);
                    // the read itself is still answered
                    world.speaker(1).mode = World.Mode.OK;
                } else if (where.equals("answered GetZoneGroupState 1") && failed.get()
                        && answered.compareAndSet(false, true)) {
                    // and it is the last thing the player answers
                    world.speaker(1).mode = World.Mode.REFUSED;
                }
            });
            run.call(1);
            run.drain();
            run.expect(answered.get(), "a call failed while the grouping was read");
            run.judge.judge(false);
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
