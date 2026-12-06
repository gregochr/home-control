package org.gregochr.home.hue.bridge;

/** The kind of bridge call, which decides how long the limiter holds back the next one (PLAN 6.2). */
public enum CallClass {

    /** A call on a group: any {@code grouped_light} or {@code scene} PUT, and any GET. */
    GROUP,

    /** A call on one light. */
    LIGHT
}
