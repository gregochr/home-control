package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;

import java.time.Duration;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening.Address;

/**
 * A room of an evening: its speaker as it is, what its listener has had, and what the service knows of it. Every time
 * is a second of the evening.
 */
final class EveningRoom {

    static final String KEY = "radio";
    private static final long LONG_AGO = -3600;

    final int number;
    int leader;
    Address address;
    Restore.Doing doing;
    Restore.Doing said;
    boolean reachable = true;
    boolean listener;
    long connectedAt = LONG_AGO;
    long lastAudio = LONG_AGO;
    boolean cantReach;
    boolean opening;
    long openFrom;
    boolean refuses;
    boolean sendFails;
    boolean sendTimesOut;
    boolean sendsTimeOutTaken;
    Long lingerUntil;
    Address landing;
    Restore.Ended ending = Restore.Ended.NONE;
    Long deafSince;
    RoomFacts facts = RoomFacts.fresh();
    /** The facts as last asked about: while they are the same, a wait is slept. */
    RoomFacts asked;
    long waitUntil;
    EveningRoom heir;
    long notBefore;
    int failures;

    EveningRoom(int number) {
        this.number = number;
    }

    static long at(long second) {
        return Duration.ofSeconds(second).toNanos();
    }

    static boolean relay(Address address) {
        return address == Address.RADIO_RELAY || address == Address.SECOND_RELAY;
    }

    static boolean direct(Address address) {
        return address == Address.RADIO_DIRECT || address == Address.SECOND_DIRECT;
    }

    static String key(Address address) {
        return address == Address.SECOND_RELAY || address == Address.SECOND_DIRECT ? "second" : KEY;
    }

    static Address ownOf(String key) {
        return "second".equals(key) ? Address.SECOND_DIRECT : Address.RADIO_DIRECT;
    }

    private static String name(Address address) {
        return address == Address.EMPTY ? "" : address.name();
    }

    private static Restore.Loaded loaded(Address address) {
        return direct(address) ? Restore.Loaded.DIRECT : Restore.Loaded.RELAY;
    }

    static boolean radio(Address address) {
        return relay(address) || direct(address);
    }

    Restore.Observation observation() {
        boolean same = facts.owed() == null || facts.owed().key().isEmpty()
            || key(address).equals(facts.owed().key());
        return reachable ? new Restore.Observation(name(address), same && relay(address), same && direct(address),
            doing) : Restore.Observation.none();
    }

    /** What the relay has seen since the debt's {@code from}. */
    Restore.Evidence heard(boolean stationAlive) {
        long from = facts.owed() == null ? RoomFacts.NEVER : facts.owed().from();
        boolean joined = at(connectedAt) >= from;
        boolean sent = at(lastAudio) >= from;
        return new Restore.Evidence(joined, joined && sent, sent, listener, listener && sent,
            stationAlive && listener && sent, ending);
    }

    void tell(RoomEvent event, long second) {
        facts = facts.on(event, at(second));
    }

    void report(boolean stationAlive, long second) {
        if (reachable) {
            said = doing;
            tell(new RoomEvent.Report(observation(), heard(stationAlive), false), second);
        }
    }

    void drop(Restore.Ended how) {
        if (listener) {
            listener = false;
            ending = how;
        }
    }

    void connect(boolean stationAlive, long second) {
        if (!cantReach && relay(address)) {
            listener = true;
            connectedAt = second;
            lastAudio = stationAlive ? second : lastAudio;
        }
    }

    void plainPlay(long second) {
        tell(new RoomEvent.PlainPlay(key(address), name(address), loaded(address)), second);
    }

    void judge(Restore.Cause cause, long judgement, long second) {
        tell(new RoomEvent.Judged(cause, judgement, key(address), name(address), loaded(address)), second);
    }

    void sent(By by, Address target, long second) {
        tell(new RoomEvent.LoadSent(by, key(target), name(target), loaded(target), name(address), doing == PLAYING), second);
    }

    void offline(long second) {
        tell(new RoomEvent.Offline(key(address), radio(address) ? name(address) : null, loaded(address), said), second);
    }

    void closing(long second) {
        tell(new RoomEvent.Closing(key(address), radio(address) ? name(address) : null, loaded(address)), second);
    }
}
