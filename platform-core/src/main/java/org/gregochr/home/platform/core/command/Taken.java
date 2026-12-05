package org.gregochr.home.platform.core.command;

/**
 * What taking the head of a queue came to: nothing, a drop of a stale command, or a command to run.
 *
 * @param handled true if a command was taken
 * @param running the command to run, or null if it was dropped or there was none
 */
record Taken(boolean handled, RunningCommand running) {

    static final Taken NONE = new Taken(false, null);
    static final Taken DROPPED = new Taken(true, null);
}
