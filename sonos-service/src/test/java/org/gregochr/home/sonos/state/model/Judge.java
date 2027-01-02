package org.gregochr.home.sonos.state.model;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.RecordComponent;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** Holds what the service says against the table, at each quiet point and at every report. */
final class Judge {

    private final Run run;
    private final Claims claims;
    /** How many of this start's reports have been looked at. */
    private int reportsChecked;
    private boolean judgedSettled;
    /** Since when each player has been, without a break, one the household served and the service holds. */
    private final Map<Integer, Long> heldSince = new java.util.HashMap<>();

    /** The clocks went past every lease: what was said so far is kept to be compared with. */
    void clocksJumped() {
        claims.clocksJumped();
    }

    void reported(String resource, Record state) {
        claims.noteFirst(resource);
    }

    /** A player the service forgets is tracked anew when it is back: its bound starts again. */
    void forgotten(int player) {
        heldSince.remove(player);
    }

    void restarted() {
        claims.restarted();
    }

    Judge(Run run) {
        this.run = run;
        this.claims = new Claims(run);
    }

    void newStart() {
        reportsChecked = 0;
    }

    boolean judgedSettled() {
        return judgedSettled;
    }

    String lastSaid(String resource) {
        return claims.lastSaid(resource);
    }

    /** Whether the report itself stands by its player being offline or refusing. */
    static boolean unusable(RoomState room) {
        List<String> unknown = room.unknown() == null ? List.of() : room.unknown().names();
        return !room.online() && !unknown.contains("online")
            || room.apiDisabled() && !unknown.contains("apiDisabled");
    }

    /** Holds every report, not only the latest at a quiet point: what is said for a moment is recorded by history. */
    void judgeReports() {
        List<RecordingReports.Report> reports = run.service.reports.reports();
        boolean news = reportsChecked < reports.size();
        for (; reportsChecked < reports.size(); reportsChecked++) {
            if (run.interleaved && reports.get(reportsChecked).state() instanceof RoomState room && unusable(room)) {
                stoodByNothing(room);
            }
        }
        // the rooms' latest reports are of one round: nothing is told between two of them
        if (news && run.interleaved) {
            followersTakeNothing();
        }
    }

    /** "A group whose coordinator is offline or refusing takes nothing from it", in the same round of reports. */
    private void followersTakeNothing() {
        for (World.Speaker speaker : run.world.speakers) {
            RoomState member = latestRoom(World.roomKey(speaker.number));
            if (member != null && leaderUnusable(World.roomKey(speaker.number), member)) {
                takesNothing(World.roomKey(speaker.number), member);
            }
        }
    }

    /** Whether the room follows another whose latest report calls it offline or refusing. */
    boolean leaderUnusable(String key, RoomState member) {
        if (member.coordinator() == null || member.coordinator().equals(key)) {
            return false;
        }
        RoomState leader = latestRoom(member.coordinator());
        return leader != null && unusable(leader);
    }

    private RoomState latestRoom(String key) {
        Object state = run.service.reports.latest().get(SonosKinds.room(ResourceKey.of(key)));
        return state instanceof RoomState room ? room : null;
    }

    private void takesNothing(String key, RoomState member) {
        List<String> unknown = member.unknown() == null ? List.of() : member.unknown().names();
        for (String each : RoomClaims.SHARED) {
            if (!unknown.contains(each)) {
                run.fail("TAKEN-FROM-UNUSABLE " + each, key + " takes " + each + " from " + member.coordinator()
                    + ", offline or refusing: " + unknown + " " + member);
            }
        }
    }

    private void stoodByNothing(RoomState room) {
        List<String> unknown = room.unknown() == null ? List.of() : room.unknown().names();
        for (String member : RoomClaims.STOOD_BY_BY_NOBODY) {
            if (!unknown.contains(member)) {
                run.fail("UNUSABLE-STOOD-BY " + member, "offline=" + !room.online() + " refusing="
                    + room.apiDisabled() + " and " + member + " not named unknown: " + unknown + " " + room);
            }
        }
    }

    void judge(boolean settled) {
        judgeReports();
        if (run.swallowed.first() != null) {
            run.fail("SWALLOWED", run.swallowed.first());
        }
        if (run.fault != null || run.loop.ready() > 0 || run.depth > 0) {
            return;
        }
        judgedSettled |= settled;
        run.oracle.answersAreIn();
        eventsApplied();
        if (run.interleaved) {
            judgeHealth();
            tellStatuses();
        }
        judgeState();
        if (run.interleaved && run.fault == null) {
            claims.judgeBound(settled);
        }
    }

    /** With nothing left to run, every event that arrived has been applied: none is left in its lane. */
    private void eventsApplied() {
        run.oracle.subs.keySet().stream().filter(run.oracle.eventsWaiting).findFirst()
            .ifPresent(key -> run.fail("EVENT-LEFT-WAITING", key + " has an event not applied with nothing to run"));
    }

    /** What is held of each speaker's health is not always told: a first failed contact changes no value. */
    private void tellStatuses() {
        for (int p = 1; p <= World.PLAYERS; p++) {
            if (run.world.served != null) {
                Listeners.tell(run, p, run.service.link.transport().status(Wiring.id(p)));
            }
        }
    }

    private void judgeState() {
        Map<String, String> snapshot = new LinkedHashMap<>();
        Map<org.gregochr.home.platform.core.ResourceId, Object> latest = run.service.reports.latest();
        for (World.Speaker speaker : run.world.speakers) {
            Object state = latest.get(SonosKinds.room(ResourceKey.of(World.roomKey(speaker.number))));
            if (state instanceof Record record) {
                snapshot.put(World.roomKey(speaker.number), valuesOf(record));
                judgeRoom(speaker.number, state);
            }
        }
        Object home = latest.get(SonosKinds.HOME);
        if (home instanceof Record record) {
            snapshot.put("home", valuesOf(record));
            if (run.interleaved && home instanceof HomeState state && run.world.served != null) {
                new HomeClaims(run, claims).judge(state);
            }
        }
        run.values.add(run.step + " " + snapshot);
    }

    private void judgeRoom(int number, Object state) {
        if (run.interleaved && state instanceof RoomState room && run.world.served != null
                && run.world.served.boots().containsKey(number)) {
            new RoomClaims(run, claims).judge(number, room);
        }
    }

    /**
     * The service's word on a player's health is bounded by the world's, not taken: one whose calls have all failed
     * for two probe periods is offline or refusing, and one that has answered them that long is usable. Inside the
     * bound it may say either.
     */
    private void judgeHealth() {
        long bound = 2 * LinkTimings.production().probePeriod().toNanos();
        // while the test's queue of a few calls drops changes, the one that would have the player tracked may be among
        // them: the bound starts again after the last drop
        if (run.droppedAt >= 0 && run.loop.nanos() - run.droppedAt < bound) {
            return;
        }
        for (int p = 1; p <= World.PLAYERS; p++) {
            if (run.world.served == null || !run.world.served.boots().containsKey(p)
                    || !run.oracle.named.get().contains(p)) {
                heldSince.remove(p);
                continue;
            }
            long held = Math.max(heldSince.computeIfAbsent(p, key -> run.loop.nanos()), run.oracle.jumpedNanos);
            World.Streak calls = run.world.streak(p);
            if (calls != null && !neverToldOfIt(p) && calls.until() - Math.max(held, calls.from()) >= bound) {
                withinTheBound(p, calls);
            }
        }
    }

    /**
     * docs/BACKLOG.md, "A speaker named back by a dropped grouping": the newest grouping was dropped by the hub's full
     * queue, so health was never told of the player. It ends with the next grouping that is heard.
     */
    private boolean neverToldOfIt(int p) {
        boolean newestUnheard = run.service.link.transport().topology()
            .map(topology -> topology.readSeq() > run.heardGrouping).orElse(false);
        return run.droppedAt >= 0 && newestUnheard && !run.service.seams.tracks(Wiring.id(p));
    }

    private void withinTheBound(int p, World.Streak calls) {
        PlayerStatus status = run.service.link.transport().status(Wiring.id(p));
        if (!agrees(calls.how(), status)) {
            run.fail("HEALTH " + calls.how(), "player " + p + " has had its calls " + calls.how() + " for "
                + (calls.until() - calls.from()) / 1_000_000_000L + " s and is held to be " + status);
        }
    }

    private static boolean agrees(World.Calls how, PlayerStatus status) {
        boolean offline = status.reachable().said() && !status.reachable().value();
        boolean refusing = status.refuses().said() && status.refuses().value();
        return switch (how) {
            case ANSWERED -> status.reachable().said() && status.reachable().value() && !refusing;
            case FAILED -> offline;
            case DISABLED -> refusing;
        };
    }

    static Object component(Record record, RecordComponent component) {
        try {
            return component.getAccessor().invoke(record);
        } catch (IllegalAccessException | InvocationTargetException e) {
            throw new IllegalStateException(e);
        }
    }

    private static String valuesOf(Record record) {
        StringBuilder text = new StringBuilder();
        for (RecordComponent component : record.getClass().getRecordComponents()) {
            if (!component.getName().equals("unknown") && !component.getName().equals("art")
                    && !component.getName().equals("mediaKey")) {
                text.append(component.getName()).append('=').append(component(record, component)).append(';');
            }
        }
        return text.toString();
    }
}
