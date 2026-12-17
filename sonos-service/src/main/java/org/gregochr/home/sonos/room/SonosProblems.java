package org.gregochr.home.sonos.room;

import java.util.Map;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.PlayerStatus;

/** The problems this service raises itself, as exceptions at enqueue and as values in outcomes. */
public final class SonosProblems {

    private static final String REASON = "reason";

    private SonosProblems() {
    }

    /**
     * No topology has been read yet, or the household is not reachable.
     *
     * @return the rejection, 503 {@code device-offline}
     */
    public static CommandRejectedException householdOffline() {
        return new CommandRejectedException(offline("The household has not been found or read yet"));
    }

    /**
     * Every speaker refuses the service.
     *
     * @return the rejection, 503 {@code api-disabled}
     */
    public static CommandRejectedException householdApiDisabled() {
        return new CommandRejectedException(apiDisabled("The speakers refuse the service; see docs/SETUP.md"));
    }

    /**
     * The room's own speaker refuses the service.
     *
     * @return the rejection, 503 {@code api-disabled}
     */
    public static CommandRejectedException roomApiDisabled() {
        return new CommandRejectedException(apiDisabled("The room's speaker refuses the service; see docs/SETUP.md"));
    }

    /**
     * A room, or the coordinator a command needs, is offline.
     *
     * @param detail what is offline
     * @return the rejection, 503 {@code device-offline}
     */
    public static CommandRejectedException roomOffline(String detail) {
        return new CommandRejectedException(offline(detail));
    }

    /**
     * Refuses a command for a speaker that refuses the service or is offline.
     *
     * @param status the speaker's last-known health
     * @param offlineDetail what to say if it is offline
     * @throws CommandRejectedException 503 {@code api-disabled} or {@code device-offline}
     */
    public static void requireUsable(PlayerStatus status, String offlineDetail) {
        if (status.apiDisabled()) {
            throw roomApiDisabled();
        }
        if (!status.online()) {
            throw roomOffline(offlineDetail);
        }
    }

    /**
     * The room is not in the catalogue, or has left the household.
     *
     * @return the rejection, 404 {@code unknown-resource}
     */
    public static CommandRejectedException unknownRoom() {
        return new CommandRejectedException(unknown("No such room"));
    }

    /**
     * A body that does not meet the rules.
     *
     * @param detail what is wrong
     * @return the rejection, 400 {@code invalid-request}
     */
    public static CommandRejectedException invalid(String detail) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request", detail,
            Map.of()));
    }

    /**
     * A body that does not meet the rules, with a machine-readable reason.
     *
     * @param detail what is wrong
     * @param reason the reason, such as {@code unknown-target}
     * @return the rejection, 400 {@code invalid-request}
     */
    public static CommandRejectedException invalid(String detail, String reason) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request", detail,
            Map.of(REASON, reason)));
    }

    /**
     * Members that name no room.
     *
     * @param invalidMembers the keys that match no room, sorted and comma-separated
     * @return the rejection, 400 {@code invalid-request} with {@code invalidMembers}
     */
    public static CommandRejectedException invalidMembers(String invalidMembers) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request",
            "Some members are not rooms of this household", Map.of("invalidMembers", invalidMembers)));
    }

    /**
     * A room asked to join its own group, which the request alone shows.
     *
     * @return the rejection, 409 {@code conflict} with {@code reason: self-join}
     */
    public static CommandRejectedException selfJoin() {
        return new CommandRejectedException(conflict("A room cannot join itself", "self-join"));
    }

    /**
     * A favourite that is not in the cached list.
     *
     * @return the rejection, 404 {@code unknown-resource}
     */
    public static CommandRejectedException unknownFavourite() {
        return new CommandRejectedException(unknown("No such favourite"));
    }

    /**
     * A resource that is not (or no longer) there.
     *
     * @param detail what is missing
     * @return the problem, 404 {@code unknown-resource}
     */
    public static Problem unknown(String detail) {
        return new Problem(ProblemType.UNKNOWN_RESOURCE, "Unknown resource", detail, Map.of());
    }

    /**
     * A device that cannot be reached.
     *
     * @param detail what cannot be reached
     * @return the problem, 503 {@code device-offline}
     */
    public static Problem offline(String detail) {
        return new Problem(ProblemType.DEVICE_OFFLINE, "Device offline", detail, Map.of());
    }

    /**
     * A speaker that answers 401 or 403.
     *
     * @param detail what to check
     * @return the problem, 503 {@code api-disabled}
     */
    public static Problem apiDisabled(String detail) {
        return new Problem(ProblemType.API_DISABLED, "API disabled", detail, Map.of());
    }

    /**
     * A {@code DELETE} of a ramp that is not there, or whose key is not the ramp's.
     *
     * @return the rejection, 404 {@code not-found} with {@code reason: no-ramp}
     */
    public static CommandRejectedException noRamp() {
        return new CommandRejectedException(new Problem(ProblemType.NOT_FOUND, "No ramp",
            "The room has no ramp, or none with that rampKey", Map.of(REASON, "no-ramp")));
    }

    /**
     * A {@code DELETE} of a ramp that is already pausing the room at its end, which can no longer be cancelled.
     *
     * @return the rejection, 409 {@code conflict} with {@code reason: ramp-ending}
     */
    public static CommandRejectedException rampEnding() {
        return new CommandRejectedException(new Problem(ProblemType.CONFLICT, "Ramp ending",
            "The room's ramp is already ending and can no longer be cancelled", Map.of(REASON, "ramp-ending")));
    }

    /**
     * A command that cannot be done in the state things are in.
     *
     * @param detail why
     * @param reason the machine-readable reason
     * @return the problem, 409 {@code conflict}
     */
    public static Problem conflict(String detail, String reason) {
        return new Problem(ProblemType.CONFLICT, "Conflict", detail, Map.of(REASON, reason));
    }

    /**
     * A ramp refused because the service already holds as many as it allows.
     *
     * @return the problem, 409 {@code conflict} with {@code reason: ramp-limit} and {@code failedStep: ramp/start}
     */
    public static Problem rampLimit() {
        return new Problem(ProblemType.CONFLICT, "Conflict", "Too many rooms are ramping at once",
            Map.of(REASON, "ramp-limit", "failedStep", "ramp/start"));
    }
}
