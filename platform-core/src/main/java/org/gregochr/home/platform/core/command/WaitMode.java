package org.gregochr.home.platform.core.command;

/**
 * What a {@code Prefer: wait} waits for (STEP-9 2.9, R21).
 */
public enum WaitMode {
    /** Until the command has a final outcome: every command, and {@code GET /v1/commands/{id}}. */
    UNTIL_FINAL,
    /** Until the command has a final outcome or, for a ramp, has been installed: {@code POST .../ramp}. */
    UNTIL_STARTED
}
