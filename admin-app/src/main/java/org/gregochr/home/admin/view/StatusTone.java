package org.gregochr.home.admin.view;

/** The colour of a command's status, in the list and in the detail panel. */
final class StatusTone {

    private StatusTone() {
    }

    /**
     * Gives the colour of a status.
     *
     * @param status the status as the service gave it
     * @return good for a success, bad for a failure, a warning for a command that was dropped, abandoned or is still
     *     going, and quiet for a merged or superseded one and for any status this app does not know
     */
    static Tone of(String status) {
        return switch (status) {
            case "succeeded" -> Tone.GOOD;
            case "failed" -> Tone.BAD;
            case "dropped_stale", "abandoned", "queued", "running" -> Tone.WARN;
            default -> Tone.OFF;
        };
    }
}
