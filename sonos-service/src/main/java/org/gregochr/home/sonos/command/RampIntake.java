package org.gregochr.home.sonos.command;

import java.util.Objects;

import org.gregochr.home.platform.core.command.RampWindow;
import tools.jackson.databind.JsonNode;

/** Turns a ramp request's body into the command to queue, against the window a start may fall in. */
public final class RampIntake {

    private final RampWindow window;

    /**
     * Creates the intake.
     *
     * @param window where a ramp's start may fall, and the longest ramp
     * @throws NullPointerException if the window is null
     */
    public RampIntake(RampWindow window) {
        this.window = Objects.requireNonNull(window, "window");
    }

    /**
     * Checks a ramp body and makes its command.
     *
     * @param body the parsed body, or null if there was none
     * @return the command
     */
    RampSpec spec(JsonNode body) {
        return new RampSpec(RampValidation.ramp(body, window));
    }
}
