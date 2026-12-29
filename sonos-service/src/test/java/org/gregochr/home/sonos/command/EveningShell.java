package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.EveningRoom.at;
import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening.Address;

/** The shell of an evening: it only reads, asks {@link Restore}, tells {@link RoomFacts} and sends. */
final class EveningShell {

    private final ShellWorld world;
    /** What is still to happen while the next read is out. */
    private final List<Runnable> whileReading = new ArrayList<>();
    private boolean closing;
    private int restores;

    EveningShell(ShellWorld world) {
        this.world = world;
    }

    int restores() {
        return restores;
    }

    boolean closing() {
        return closing;
    }

    void close() {
        closing = true;
    }

    void whileReading(Runnable what) {
        whileReading.add(what);
    }

    private void tell(EveningRoom room, RoomEvent event) {
        room.tell(event, world.second());
    }

    void tick(EveningRoom room) {
        if (room.facts().asksARead()) {
            // The one read a doubted report asks for.
            read(room);
        }
        boolean asleep = room.book.version(room.name()) == room.asked && at(world.second()) - room.waitUntil < 0;
        if (handedOnInBackOff(room)) {
            return;
        }
        if (room.facts().owed() == null || !closing && (asleep || world.second() < room.notBefore)) {
            return;
        }
        Restore.Observation seen = read(room);
        Restore.Decision decision = decide(room, seen);
        if (!whileReading.isEmpty()) {
            // The answer is applied only if the facts are still the same.
            RoomFacts before = room.facts();
            List<Runnable> due = List.copyOf(whileReading);
            whileReading.clear();
            due.forEach(Runnable::run);
            if (decision instanceof Restore.Send || !room.facts().equals(before)) {
                decision = decide(room, seen);
            }
        }
        world.trace(room, seen.address() + " " + seen.doing() + " "
            + (room.facts().owed() == null ? "-" : room.facts().owed().cause()) + " -> " + decision);
        apply(room, decision);
        room.asked = room.book.version(room.name());
    }

    /** Handing on sends nothing, so no back-off holds it (RelaySupervisor.tick). */
    private boolean handedOnInBackOff(EveningRoom room) {
        boolean leftWithIt = room.facts().owed() != null && !room.facts().leads() && room.heir != null;
        if (!leftWithIt || world.second() >= room.notBefore) {
            return false;
        }
        Restore.Decision to = decide(room, newRead(room));
        boolean handed = to instanceof Restore.Leave leave && leave.why() == Restore.Why.HANDED_ON;
        if (handed) {
            apply(room, to);
        }
        return handed;
    }

    private Restore.Decision decide(EveningRoom room, Restore.Observation seen) {
        return Restore.decide(room.facts(), seen, room.heard(world.stationAlive(room)), at(world.second()),
            room.heir != null);
    }

    private void apply(EveningRoom room, Restore.Decision decision) {
        switch (decision) {
            case Restore.Send _ -> send(room);
            case Restore.Wait wait -> room.waitUntil = wait.until();
            case Restore.Leave leave -> end(room, leave.why());
        }
    }

    private void left(EveningRoom room, Restore.Why why) {
        tell(room, RoomEvent.Left.of(why, room.facts().owed(), at(world.second())));
    }

    private void end(EveningRoom room, Restore.Why why) {
        Restore.Owed owed = room.facts().owed();
        if (owed == null) {
            // Paid while the read was out.
            return;
        }
        if (why == Restore.Why.HANDED_ON) {
            tell(room.heir, new RoomEvent.Inherit(room.name()));
            tell(room, new RoomEvent.Regrouped(true));
            if (closing) {
                tick(room.heir);
            }
            return;
        }
        boolean joined = room.heard(world.stationAlive(room)).joined();
        left(room, why);
        boolean atRest = room.doing == STOPPED || room.doing == PAUSED;
        if (owed.loaded() == Restore.Loaded.RELAY && !joined && atRest && room.reachable
                && EveningRoom.relay(room.address) && why != Restore.Why.UNREACHABLE) {
            swap(room);
        }
    }

    /** A new run: nothing is closing. */
    void restart() {
        closing = false;
    }

    /** The quiet swap: the station's own address, without Play, which the speaker tells of. */
    void swap(EveningRoom room) {
        room.tellOwn(new RoomEvent.QuietSwap(), world.second());
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = EveningRoom.ownOf(EveningRoom.key(room.address));
        room.doing = STOPPED;
        room.opening = false;
        room.report(world.stationAlive(room), world.second());
    }

    private void send(EveningRoom room) {
        restores++;
        Address own = EveningRoom.ownOf(room.facts().owed().key());
        long load = room.sent(By.RESTORE, own, RoomFacts.NEVER, world.second());
        if (room.sendsTimeOutTaken) {
            room.drop(Restore.Ended.BY_SPEAKER);
            room.address = own;
            room.doing = STOPPED;
            room.opening = false;
            room.report(world.stationAlive(room), world.second());
            room.answered(load, Restore.Delivery.UNSURE, false, world.second());
            backOff(room);
            world.restored(room, ShellWorld.Fate.TIMED_OUT);
        } else if (room.refuses) {
            room.refusedTheAddress(load, world.second());
            backOff(room);
            world.restored(room, ShellWorld.Fate.REFUSED);
        } else if (room.sendFails) {
            room.sendFails = false;
            room.answered(load, null, false, world.second());
            backOff(room);
            world.restored(room, ShellWorld.Fate.NEVER_ARRIVED);
        } else if (room.sendTimesOut) {
            room.sendTimesOut = false;
            room.landing = own;
            room.answered(load, Restore.Delivery.UNSURE, false, world.second());
            backOff(room);
            world.restored(room, ShellWorld.Fate.TIMED_OUT);
        } else {
            room.failures = 0;
            room.drop(Restore.Ended.BY_SPEAKER);
            room.address = own;
            boolean stands = room.deadStands && !world.stationAlive(room);
            room.doing = stands ? Restore.Doing.STOPPED : TRANSITIONING;
            room.opening = !stands;
            room.openFrom = world.second();
            room.answered(load, Restore.Delivery.ANSWERED, false, world.second());
            world.restored(room, ShellWorld.Fate.ANSWERED);
            room.report(world.stationAlive(room), world.second());
        }
    }

    private void backOff(EveningRoom room) {
        room.notBefore = world.second() + Math.min(60, 5 << Math.min(room.failures, 4));
        room.failures++;
    }

    /** A read the stories have newly gained: whatever it draws, every other draw of the evening stays where it was. */
    Restore.Observation newRead(EveningRoom room) {
        world.readingApart(true);
        Restore.Observation seen = read(room);
        world.readingApart(false);
        return seen;
    }

    /** The speaker check asks: a state that differs from the last told is read in full. */
    void check(EveningRoom room) {
        if (room.reachable && (room.said != room.doing || room.unreadSinceSpell)) {
            room.unreadSinceSpell = false;
            room.probed(world.second(), newRead(room));
        }
    }

    /**
     * The full read a gap asks for, told like any read; it draws from a stream of its own. Only one that is answered
     * says anything to the story.
     */
    Restore.Observation gapRead(EveningRoom room) {
        world.readingAGap(true);
        Restore.Observation seen = room.observation();
        if (seen.address() != null) {
            world.read(room, seen.doing());
        }
        tell(room, new RoomEvent.Seen(seen, room.heard(world.stationAlive(room)),
            RoomEvent.From.READ, RoomFacts.NEVER));
        if (seen.address() != null) {
            room.probed(world.second(), seen);
        }
        world.readingAGap(false);
        return seen;
    }

    /** The speaker is read, and what it shows told before anything is asked of it. */
    private Restore.Observation read(EveningRoom room) {
        Restore.Observation seen = room.observation();
        world.read(room, seen.doing());
        tell(room, new RoomEvent.Seen(seen, room.heard(world.stationAlive(room)),
            RoomEvent.From.READ, RoomFacts.NEVER));
        return seen;
    }

    void shutdown(List<EveningRoom> leaders) {
        leaders.forEach(this::read);
        leaders.forEach(room -> {
            room.closing(world.stationAlive(room), world.second());
            tick(room);
            // A quiet swap, or nothing: the relay's address dies with the service.
            if (EveningRoom.relay(room.address) && room.reachable) {
                swap(room);
            }
        });
    }
}
