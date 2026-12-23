package org.gregochr.home.sonos.relay;

/** Whether a station is one that can be relayed (docs/STEP-11.md 3.2, point 3). */
public enum Verdict {
    /** Not judged yet. */
    PENDING,
    /** One continuous MP3 or ADTS stream arriving at about real-time speed. */
    SUITABLE,
    /** Not such a stream; the station has stopped. */
    UNSUITABLE
}
