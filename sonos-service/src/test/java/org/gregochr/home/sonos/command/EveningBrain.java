package org.gregochr.home.sonos.command;

/**
 * What the player of the evenings tells the thing that decides, and asks it: the shell's part, without I/O. One per
 * room that leads music. Times are ticker readings.
 */
interface EveningBrain {

    /** Who sends a load. */
    enum By { PRESS, MOVE, RESTORE }

    /** How a load ended. */
    enum Outcome { ANSWERED, UNSURE, NEVER }

    /** A press here: music or silence, and whether it ran (for silence: reached the speaker). */
    void press(boolean music, boolean ran, long now);

    /** A command waits to run, or waits no more. */
    void waiting(boolean is);

    /** A load with Play goes out. */
    void loadSent(By by, String address, String replaced, boolean replacedPlaying, long now);

    void outcome(Outcome outcome, long now);

    /** A plain play ran on a room holding this address. */
    void plainPlay(String address, long now);

    /** The speaker reports. */
    void report(String address, Restore.Doing doing, Restore.Evidence heard, long now);

    /** The service judges something of the room: a station failed, a listener lost, left over, or handed back. */
    void judged(Restore.Cause cause, String address, Restore.Doing doing, long now);

    /** The speaker has gone offline, holding this. */
    void offline(String address, Restore.Doing doing, long now);

    /** It says something for the first time since. */
    void firstWord(long now);

    /** Shutdown has begun. */
    void closing(long now);

    boolean owes();

    /** The moment "since" counts from for the debt. */
    long from();

    /** The decision for a read: {@code address} null when nothing answered. */
    Restore.Decision decide(String address, Restore.Doing doing, Restore.Evidence heard, long now);

    /** The decision is applied: a debt ends, or a read is noted. */
    void apply(Restore.Decision decision, long now);

    /** Whether something has happened, once, after which a wait is to be asked about before its time. */
    boolean woken();
}
