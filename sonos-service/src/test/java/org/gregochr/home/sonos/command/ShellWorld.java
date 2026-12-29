package org.gregochr.home.sonos.command;

/** The world a shell of {@link EveningShell} runs in, and what it is told of the shell's doings. */
interface ShellWorld {

    /** How a restore ended: the last is a send that certainly never arrived. */
    enum Fate { ANSWERED, REFUSED, TIMED_OUT, NEVER_ARRIVED }

    long second();

    /** Whether the station this room holds is alive. */
    boolean stationAlive(EveningRoom room);

    default void trace(EveningRoom room, String what) {
    }

    /** While it is so, the read being told is one the stories have newly gained (and draws apart). */
    default void readingApart(boolean is) {
    }

    /** While it is so, the read being told is the one a gap asked for (and draws apart). */
    default void readingAGap(boolean is) {
    }

    /** A read has been made and told. */
    default void read(EveningRoom room, Restore.Doing doing) {
    }

    /** A restore went out, and this became of it. */
    default void restored(EveningRoom room, Fate fate) {
    }
}
