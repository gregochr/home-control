package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.gregochr.home.sonos.command.Rooms.ALBUM;
import static org.gregochr.home.sonos.command.Rooms.DIRECT;
import static org.gregochr.home.sonos.command.Rooms.KEY;
import static org.gregochr.home.sonos.command.Rooms.RELAY;
import static org.gregochr.home.sonos.command.Rooms.ended;
import static org.gregochr.home.sonos.command.Rooms.joinedOnly;
import static org.gregochr.home.sonos.command.Rooms.judged;
import static org.gregochr.home.sonos.command.Rooms.listening;
import static org.gregochr.home.sonos.command.Rooms.load;
import static org.gregochr.home.sonos.command.Rooms.nobody;
import static org.gregochr.home.sonos.command.Rooms.offline;
import static org.gregochr.home.sonos.command.Rooms.oldListener;
import static org.gregochr.home.sonos.command.Rooms.report;
import static org.gregochr.home.sonos.command.Rooms.seconds;
import static org.gregochr.home.sonos.command.Rooms.seen;

import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.gregochr.home.sonos.command.Restore.Cause;
import org.gregochr.home.sonos.command.Restore.Delivery;
import org.gregochr.home.sonos.command.Restore.Doing;
import org.gregochr.home.sonos.command.Restore.Ended;
import org.gregochr.home.sonos.command.Restore.Evidence;
import org.gregochr.home.sonos.command.Restore.Loaded;
import org.gregochr.home.sonos.command.Restore.Observation;
import org.gregochr.home.sonos.command.Restore.Shown;
import org.junit.jupiter.api.Test;

/**
 * The whole decision: every run of three things learned after a load, or after nothing, against every read, at times
 * either side of its waits. What must hold of every answer.
 */
class RestoreWalkTest {

    private static final List<RoomEvent> EVENTS = List.of(
        new RoomEvent.Press(true, true), new RoomEvent.Press(true, false), new RoomEvent.Press(false, true),
        new RoomEvent.Press(false, false), new RoomEvent.Waiting(true), new RoomEvent.Judging(true),
        load(RoomEvent.By.PRESS, RELAY, false), load(RoomEvent.By.MOVE, RELAY, true),
        load(RoomEvent.By.RESTORE, DIRECT, false), new RoomEvent.Answered(Delivery.UNSURE, false),
        new RoomEvent.PlainPlay(KEY, RELAY, Loaded.RELAY), report(RELAY, Doing.PLAYING, listening()),
        report(RELAY, Doing.STOPPED), report(RELAY, Doing.PAUSED), report(RELAY, Doing.TRANSITIONING),
        report(ALBUM, Doing.PLAYING), new RoomEvent.Read(Observation.none()), judged(Cause.STATION_FAILED, 1),
        judged(Cause.LISTENER_LOST, 2), judged(Cause.LEFT_OVER, 3), offline(Doing.PLAYING),
        new RoomEvent.Closing(KEY, RELAY, Loaded.RELAY), new RoomEvent.Regrouped(false), new RoomEvent.Restoring());

    private static final List<Observation> READS = reads();
    private static final List<Evidence> HEARD = List.of(nobody(), joinedOnly(), listening(), oldListener(),
        ended(Ended.BY_SPEAKER), ended(Ended.STUCK));
    private static final long[] LATER = {1, 9, 40, 700};

    private static List<Observation> reads() {
        List<Observation> reads = new ArrayList<>(List.of(Observation.none()));
        for (String address : List.of(RELAY, DIRECT, ALBUM, "other", "", "x-rincon:192.0.2.1")) {
            for (Doing doing : Doing.values()) {
                reads.add(seen(address, doing));
            }
        }
        return reads;
    }

    /** Each distinct facts, and when its last event was learned. */
    private static Set<RoomFacts> facts() {
        Set<RoomFacts> all = new LinkedHashSet<>();
        for (RoomEvent first : EVENTS) {
            for (RoomEvent second : EVENTS) {
                for (RoomEvent third : EVENTS) {
                    all.add(RoomFacts.fresh().on(first, 0).on(second, seconds(2)).on(third, seconds(4)));
                }
            }
        }
        return all;
    }

    @Test
    void noAnswerBreaksWhatMustAlwaysHold() {
        List<String> broken = new ArrayList<>();
        for (RoomFacts facts : facts()) {
            for (Observation seen : READS) {
                for (Evidence heard : HEARD) {
                    for (long later : LATER) {
                        check(facts, seen, heard, seconds(4 + later), broken);
                    }
                }
            }
        }
        assertThat(broken).isEmpty();
    }

    private static void check(RoomFacts facts, Observation seen, Evidence heard, long now, List<String> broken) {
        Restore.Decision decision = Restore.decide(facts, seen, heard, now);
        String wrong = switch (decision) {
            case Restore.Send _ -> wrongSend(facts, seen, heard, now);
            case Restore.Wait wait -> wrongWait(facts, seen, heard, now, wait);
            case Restore.Leave _ -> null;
        };
        if (wrong != null && broken.size() < 5) {
            broken.add(wrong + ": " + facts + " " + seen + " " + heard + " at " + now);
        }
    }

    private static String wrongSend(RoomFacts facts, Observation seen, Evidence heard, long now) {
        String address = wrongAddress(facts, seen);
        if (address != null) {
            return address;
        }
        if (facts.last() == RoomFacts.Last.SILENCE && !facts.quickStop()) {
            return "sent into a silence";
        }
        if (!facts.closing() && Restore.sound(facts.owed(), seen, heard, now)) {
            return "sent on sound";
        }
        return theRoomsToSend(facts, now) ? null : "sent when not the room's to send";
    }

    private static String wrongAddress(RoomFacts facts, Observation seen) {
        Shown shown = Restore.shown(seen, facts.owed());
        boolean playing = seen.doing() == Doing.PLAYING;
        if (shown == Shown.UNREADABLE || shown == Shown.FOLLOWS) {
            return "sent unread or to a follower";
        }
        boolean elsewhere = shown == Shown.REPLACED || shown == Shown.OTHER;
        if (elsewhere && (playing || !Restore.wasThere(seen, facts.owed()))) {
            return "sent over something else";
        }
        return playing && shown != Shown.OWED_RELAY ? "sent over sound" : null;
    }

    private static boolean theRoomsToSend(RoomFacts facts, long now) {
        return facts.leads() && (facts.closing() || facts.owed().tries() < Restore.TRIES)
            && now - facts.owed().madeAt() < Restore.OWED_FOR;
    }

    private static String wrongWait(RoomFacts facts, Observation seen, Evidence heard, long now, Restore.Wait wait) {
        if (facts.closing() && !facts.commandWaiting()) {
            return "waited at shutdown";
        }
        if (wait.until() - now <= 0 || wait.until() - (facts.owed().madeAt() + Restore.OWED_FOR) > 0) {
            return "a wait that is not ahead, or past the debt's end";
        }
        // Rows 8 and 9 wait before the speaker's state is looked at at all: what they were waiting on is not this.
        if (facts.asked() || facts.regroupedAt() != RoomFacts.NEVER) {
            return null;
        }
        Restore.Decision then = Restore.decide(facts, seen, heard, wait.until());
        return then.equals(new Restore.Leave(Restore.Why.STOPPED_BY_PERSON)) ? "waiting made a stop a person's" : null;
    }
}
