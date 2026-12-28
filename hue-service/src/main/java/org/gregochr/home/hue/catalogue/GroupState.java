package org.gregochr.home.hue.catalogue;

import java.time.Instant;

import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.Unknown;

/**
 * The reported state of a room or zone (PLAN 6.1). {@code brightness} and {@code activeScene} are null, and shown
 * as null, when the group has no dimmable lights or no single active scene.
 *
 * @param id the group's opaque id
 * @param online the platform's member: whether commands to the bridge can work (the bridge's usable flag)
 * @param on whether the group's lights are on, from its grouped light
 * @param brightness the grouped light's brightness in percent, two decimals
 * @param mirek the rounded mean colour temperature of the group's lit lights that show one, or null; approximate
 *     (see {@link StateProjector}), and never part of settle matching (STEP-9 2.6, D23)
 * @param activeScene the key of the one active scene in the group, or null
 * @param snapshotAt when the group's snapshot was taken (PLAN 6.6), or null if it has none, which tells a client
 *     that a restart lost it
 * @param unknown the members the service does not know yet (ADR-0045): they say nothing, whatever they show
 */
public record GroupState(String id, boolean online, Boolean on, Double brightness, Integer mirek,
        String activeScene, Instant snapshotAt,
        @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown) implements ReportsOnline {

    /** A state of which everything is known. */
    public GroupState(String id, boolean online, Boolean on, Double brightness, Integer mirek, String activeScene,
            Instant snapshotAt) {
        this(id, online, on, brightness, mirek, activeScene, snapshotAt, Unknown.NONE);
    }

    /**
     * The group's members before its state is built, each said or unknown.
     *
     * @param id the group's opaque id
     * @param online whether commands can work
     * @param on whether its lights are on
     * @param brightness its brightness
     * @param mirek its colour temperature
     * @param activeScene its one active scene
     * @param snapshotAt when its snapshot was taken
     */
    public record Said(Known<String> id, Known<Boolean> online, Known<Boolean> on, Known<Double> brightness,
                       Known<Integer> mirek, Known<String> activeScene, Known<Instant> snapshotAt) {
    }

    /**
     * The one way the service makes a state: what is unknown is taken from the members themselves.
     *
     * @param said the members
     * @return the state
     */
    static GroupState of(Said said) {
        return new GroupState(said.id().orElse(null), said.online().orElse(false), said.on().orElse(null),
            said.brightness().orElse(null), said.mirek().orElse(null), said.activeScene().orElse(null),
            said.snapshotAt().orElse(null), Unknown.from(GroupState.class, said));
    }
}
