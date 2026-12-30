package org.gregochr.home.sonos.command;

import java.util.List;

import org.gregochr.home.sonos.command.HouseholdWorld.Aim;
import org.gregochr.home.sonos.command.HouseholdWorld.Draw;
import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * How often, how long and how many: every number the random stories draw by. Nothing else is here: a change to this
 * file counts only once the reviewer has signed it off (version 3, section 16). A chance "in n" is one in n; a
 * {@link Span} is a number from {@code from} to {@code from + width - 1}.
 */
final class Weights {

    /** A number drawn evenly. */
    record Span(int from, int width) {
    }

    // --- The story as a whole.

    static final int STEPS = 60;
    /** Every speaker that leads and can be reached is asked its state this often (STEP-4, "The probe"). */
    static final int PROBE_EVERY = 60;
    /** SpeakerChecks: how often a player just marked offline, or just back, is checked, and for how long. */
    static final int QUICK_EVERY = 10;
    static final int QUICK_FOR = 120;
    /** The least time between checks that a sign of life asks for (SpeakerChecks.SIGN_SPACING). */
    static final int ASK_APART = 2;
    /** How long after the look the speaker check's news comes: a compare, then a read of three calls (assumed). */
    static final Span CHECK_TOLD_AFTER = new Span(1, 5);
    static final int EITHER_ROOM = 2;
    /** One story in so many has a release, but for the run that draws them thickly, where one step in so many is. */
    static final int STORY_WITH_A_RELEASE = 10;
    static final int STEP_THAT_IS_A_RELEASE = 20;
    static final int RELEASE_THAT_KILLS = 3;
    static final List<Address> START = List.of(Address.RADIO_RELAY, Address.RADIO_RELAY, Address.RADIO_DIRECT,
        Address.SECOND_RELAY, Address.ALBUM, Address.EMPTY);
    static final List<Address> RADIO = List.of(Address.RADIO_RELAY, Address.SECOND_RELAY,
        Address.RADIO_DIRECT, Address.SECOND_DIRECT);

    // --- Reports and what is told.

    static final int REPORT_NAMES_NO_ADDRESS = 200;
    static final int ACT_REPORT_LOST = 3;
    static final int ACT_REPORT_LATE = 5;
    static final Span ACT_LATE_BY = new Span(1, 20);
    static final int DECK_PAUSE_REPORT_LOST = 4;

    // --- Calls of ours.

    static final List<String> FAVOURITE_ANSWERS = List.of("ANSWERED", "ANSWERED", "ANSWERED", "TIMES_OUT",
        "TIMES_OUT", "STOPPED", "STOPS_AFTER", "NEVER_ARRIVES");
    static final int ALBUM_NEVER_ARRIVES = 10;
    static final int PRESS_GOES_NOWHERE = 5;
    static final int PAUSE_LEAVES_A_RADIO_STOPPED = 2;
    static final int PLAY_TIMES_OUT = 4;
    static final int TOGGLED_PLAY_TIMES_OUT = 5;
    static final int TOGGLE_QUEUED_FOR = 5;
    static final int MOVE_TIMES_OUT = 3;
    static final int SOMETHING_MEANWHILE = 2;
    static final int A_SPELL_RATHER_THAN_A_GROUP = 2;
    static final Span NEVER_ARRIVES_AFTER = new Span(1, 5);
    static final int OWN_STOP_AFTER = 2;

    // --- The speakers, stations and relay.

    static final int PAUSE_IN_THE_APP = 3;
    static final int APP_CHOOSES_ANEW = 2;
    static final List<Address> APP_CHOICES = List.of(Address.RADIO_DIRECT, Address.SECOND_DIRECT, Address.ALBUM,
        Address.RADIO_RELAY, Address.SECOND_RELAY);
    static final List<Restore.Doing> BACK_DOING = List.of(Restore.Doing.STOPPED, Restore.Doing.STOPPED,
        Restore.Doing.PLAYING, Restore.Doing.TRANSITIONING, Restore.Doing.PAUSED);
    static final int BACK_HOLDING_NOTHING = 3;
    static final int BACK_AND_CONNECTS = 2;
    static final Span BACK_STILL_OPENING_FOR = new Span(1, 60);
    static final List<Integer> LINGERS = List.of(5, 10, 40);
    static final Span DIES_WITH_THE_CALL_OUT_AFTER = new Span(1, 5);
    static final Span DIES_AND_STAYS_AWAY = new Span(5, 120);
    static final int LISTENER_EVENTS = 4;
    static final int STATION_GETS_SLOW = 3;
    static final List<Integer> OPENING_TIMES = List.of(3, 25, 60);
    static final List<String> STATIONS = List.of("radio", "second");
    static final List<Address> LEAVER_SHOWS = List.of(Address.EMPTY, Address.ALBUM, Address.RADIO_RELAY,
        Address.RADIO_DIRECT);
    static final int LEAVER_IS_STARTED = 3;
    static final Span STARTED_AFTER = new Span(1, 20);
    static final int SETTLES_INTO = 3;
    static final int STOPS_BY_ITSELF = 100;
    static final int STOPS_BY_ITSELF_WHERE_AIMED = 10;
    static final int STOPS_AT_ONCE = 2;
    static final Span STOPS_AFTER = new Span(1, 10);
    static final Span OVERTAKEN_STALE_LANDS = new Span(1, 15);
    static final int STALE_LOST_WHERE_AIMED = 10;
    static final int STALE_KEPT = 4;
    /** In the run that draws the delay inside thickly, one event in so many is up to 5 s late. */
    static final int LATE_INSIDE_WHERE_AIMED = 4;

    private Weights() {
    }

    /** What the flags of a room's speaker are changed by. */
    static void flags(HouseholdWorld world, EveningRoom room) {
        switch (world.next(Draw.ANSWERS, 5)) {
            case 0 -> room.sendFails = true;
            case 1, 2 -> room.sendTimesOut = true;
            case 3 -> room.sendsTimeOutTaken = !room.sendsTimeOutTaken;
            default -> room.refuses = !room.refuses;
        }
    }

    /** The steps a story draws from, a step listed twice drawn twice as often. */
    static List<Runnable> steps(Household story, EveningRoom room, EveningRoom any) {
        return List.of(() -> story.favourite(room), () -> story.favourite(room), () -> story.album(room),
            () -> story.pause(room), () -> story.play(room), () -> story.toggle(room), () -> story.move(room),
            () -> story.appStop(room), () -> story.appStop(room), () -> story.appOther(room),
            () -> story.spell(room), () -> story.listener(room), story::station, () -> story.flags(room),
            () -> story.swap(room), () -> story.swap(room), () -> story.group(any), () -> story.speaker(room),
            () -> story.spell(room), () -> story.dies(room));
    }

    /** Time passes between two steps: mostly a little, sometimes past every limit, sometimes hours. */
    static void pass(HouseholdWorld world) {
        int kind = world.next(20);
        if (kind < 9) {
            world.advance(world.next(6));
        } else if (kind < 16) {
            world.advance(5 + world.next(40));
        } else if (kind < 19) {
            world.advance(60 + world.next(600));
        } else {
            world.advance(700);
            world.t += HouseholdWorld.HOUR * (1 + world.next(4));
            world.advance(1);
        }
    }

    /** How long after it was sent a timed-out call lands, or -1 for one that never does. */
    static long lands(HouseholdWorld world, Aim aim) {
        if (aim == Aim.STALE_CALL) {
            // Spread over both sides of the 10 minutes it counts, unless something passes it first.
            int where = world.next(Draw.LANDINGS, 4);
            return where == 0 ? 590 + world.next(Draw.LANDINGS, 10)
                : where == 1 ? 600 + world.next(Draw.LANDINGS, 10) : 5 + world.next(Draw.LANDINGS, 656);
        }
        if (world.chance(Draw.LANDINGS, 3)) {
            return -1;
        }
        // As they would really be: nine in ten within 15 s, one in ten within 2 min, one in a hundred later.
        int kind = world.next(Draw.LANDINGS, 100);
        return kind < 90 ? 1 + world.next(Draw.LANDINGS, 15) : kind < 99 ? 16 + world.next(Draw.LANDINGS, 105)
            : 121 + world.next(Draw.LANDINGS, 540);
    }

    /** Section 14, outside: how long what comes from outside is on its way before the service stamps it. */
    static int outside(HouseholdWorld world, RoomEvent event) {
        if (world.forced != null) {
            return world.forced;
        }
        boolean fromOutside = event instanceof RoomEvent.Seen || event instanceof RoomEvent.Offline;
        Draw from = world.apart != null ? world.apart : Draw.TELLING;
        int by = fromOutside && world.chance(from, 6) ? 1 + world.next(from, 25) : 0;
        // The service's own read is known to it before it decides (section 12): drawn for, and not held.
        return ownRead(event) ? 0 : by;
    }

    /** Inside, from the stamp to the memory: 95 in 100 at once, 1 in 500 up to 5 s, the rest a second. */
    static int inside(HouseholdWorld world, RoomEvent event) {
        if (ownRead(event)) {
            return 0;
        }
        // Drawn for the service's own too, and thrown away, so that no other event's delay shifts.
        int by = drawnInside(world);
        return underTheLock(event) ? 0 : by;
    }

    private static int drawnInside(HouseholdWorld world) {
        if (world.aim == Aim.INSIDE) {
            return world.chance(Draw.INSIDE, LATE_INSIDE_WHERE_AIMED) ? 1 + world.next(Draw.INSIDE, 5) : 0;
        }
        int draw = world.next(Draw.INSIDE, 500);
        if (draw == 0) {
            return 1 + world.next(Draw.INSIDE, 5);
        }
        return draw < 25 ? 1 : 0;
    }

    /**
     * Sections 14 and 15: what the thread that holds the coordinator's lock, or that accepts the command, did itself,
     * and that it is closing, is told in the same step, through no queue.
     */
    private static boolean underTheLock(RoomEvent event) {
        return switch (event) {
            case RoomEvent.Press _, RoomEvent.Waiting _, RoomEvent.PressRan _, RoomEvent.PlainPlay _,
                RoomEvent.LoadSent _, RoomEvent.Answered _, RoomEvent.OtherPlayed _, RoomEvent.Left _,
                RoomEvent.Inherit _, RoomEvent.QuietSwap _, RoomEvent.Closing _ -> true;
            default -> false;
        };
    }

    private static boolean ownRead(RoomEvent event) {
        return event instanceof RoomEvent.Seen seen && seen.from() == RoomEvent.From.READ;
    }
    /** Of a leaving's own STOPPED on the old address: not told, told just before the group is, just after. */
    static final int LEAVE_STOP_TOLD = 3;
}
