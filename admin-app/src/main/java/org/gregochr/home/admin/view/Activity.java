package org.gregochr.home.admin.view;

/** Says whether a resource has a command in flight, or one that has finished and whose effect is not yet seen. */
final class Activity {

    private Activity() {
    }

    /**
     * Gives the word for a resource's activity.
     *
     * @param pendingCommandId the newest queued or running command, or null
     * @param desiredPresent whether a command's intent is held in {@code desired}
     * @return {@code pending} when a command is queued or running, {@code settling} when only the intent is held,
     *     otherwise the empty text
     */
    static String of(String pendingCommandId, boolean desiredPresent) {
        if (pendingCommandId != null) {
            return "pending";
        }
        return desiredPresent ? "settling" : "";
    }
}
