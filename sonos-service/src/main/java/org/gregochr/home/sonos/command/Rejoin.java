package org.gregochr.home.sonos.command;

/**
 * What a reload that starts a room again after a speaker rejoined its pair must still find (docs/STEP-11.md section
 * 11). It is asked with the coordinator's lock held, so it waits for nothing.
 */
public interface Rejoin {

    /**
     * Whether the room may still be started: nothing has been commanded, the pair is as it was, the 60 s have not
     * passed, it has not been heard playing and the service is not shutting down.
     *
     * @return true while all of that holds
     */
    boolean holds();

    /**
     * The volume of the speaker that was playing; the room is never left louder than this.
     *
     * @return the volume
     */
    int volume();
}
