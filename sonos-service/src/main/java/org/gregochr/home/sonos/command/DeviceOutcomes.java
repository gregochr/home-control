package org.gregochr.home.sonos.command;

import java.util.LinkedHashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.Set;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.SonosProblems;

/**
 * Turns what a speaker answered into the outcome the caller sees (docs/STEP-4.md, "Failure mapping"). A problem names
 * the step it failed at and never carries a URI, a device id or an exception message.
 */
final class DeviceOutcomes {

    static final String FAILED_STEP = "failedStep";
    static final String REASON = "reason";

    private DeviceOutcomes() {
    }

    static Outcome.Failed failed(CallResult.Failure<?> failure) {
        return failed(failure, failure.step().label());
    }

    static Outcome.Failed failed(CallResult.Failure<?> failure, String failedStep) {
        return new Outcome.Failed(withStep(problem(failure), failedStep));
    }

    /** A failure that also names the room and the favourite it was for (docs/PLAN.md section 5.5). */
    static Outcome.Failed failed(CallResult.Failure<?> failure, Map<String, String> context) {
        return new Outcome.Failed(withContext(withStep(problem(failure), failure.step().label()), context));
    }

    /** The same outcome, with the context added to its problem if it is a failure. */
    static Outcome.Executed withContext(Outcome.Executed outcome, Map<String, String> context) {
        return outcome instanceof Outcome.Failed failed
            ? new Outcome.Failed(withContext(failed.problem(), context)) : outcome;
    }

    /** A room, member or target that is no longer in the household when the command runs. */
    static Outcome.Failed unknown(String failedStep, String detail) {
        return new Outcome.Failed(withStep(SonosProblems.unknown(detail), failedStep));
    }

    /** The speakers did not end up grouped as asked within the time allowed. */
    static Outcome.Failed regroupMismatch() {
        return new Outcome.Failed(withStep(SonosProblems.conflict("The speakers did not regroup in time",
            "regroup-mismatch"), "regroup"));
    }

    /** A favourite that is no longer listed when it comes to play. */
    static Outcome.Failed favouriteGone(Map<String, String> context) {
        return new Outcome.Failed(withContext(withStep(SonosProblems.unknown("The favourite is no longer listed"),
            "browse"), context));
    }

    /** A favourite with nothing the service knows how to play; nothing was sent. */
    static Outcome.Failed noPlayableUri(Map<String, String> context) {
        return new Outcome.Failed(withContext(withStep(SonosProblems.conflict(
            "The favourite has no URI the service can play", "no-playable-uri"), "play"), context));
    }

    static Outcome.Failed lockWait() {
        return new Outcome.Failed(new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout",
            "The command waited too long for the speakers to be free",
            Map.of(FAILED_STEP, "lock", REASON, "lock-wait")));
    }

    static Outcome.Failed gone() {
        return new Outcome.Failed(SonosProblems.unknown("The room is no longer in the household"));
    }

    /** The room is in a group whose coordinator's address could not be accepted, so nothing can be sent to it. */
    static Outcome.Failed noCoordinator() {
        return new Outcome.Failed(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline",
            "The room's group has no coordinator that can be reached", Map.of(REASON, "no-coordinator")));
    }

    /**
     * Why a room's group cannot be commanded, as the topology reads now.
     *
     * @param group the room's group, empty if the room is in none
     * @return the outcome that ends the command, or empty if the group has a coordinator to send to
     */
    static Optional<Outcome.Failed> unusable(Optional<Group> group) {
        if (group.isEmpty()) {
            return Optional.of(gone());
        }
        return group.get().coordinator() == null ? Optional.of(noCoordinator()) : Optional.empty();
    }

    /**
     * A room's group as a command can use it, or why it cannot.
     *
     * @param group the group, or null when the command cannot go on
     * @param failure the outcome that ends the command, or null when it can go on
     */
    record Usable(Group group, Outcome.Failed failure) {

        /** True if the command can go on with the group. */
        boolean ok() {
            return failure == null;
        }
    }

    /**
     * The same as {@link #unusable}, with the group in hand when there is one to use, so a caller reads it without
     * unwrapping an optional.
     *
     * @param group the room's group, empty if the room is in none
     * @return the group to use, or the outcome that ends the command
     */
    static Usable usable(Optional<Group> group) {
        Optional<Outcome.Failed> failure = unusable(group);
        return new Usable(failure.isPresent() ? null : group.orElse(null), failure.orElse(null));
    }

    /**
     * Whether the room's group, read again after a lock wait, is the group the command planned for: the same
     * coordinator and the same members, whatever their order. A group that cannot be read is not the same.
     *
     * @param planned the group the command's targets were built from
     * @param now the room's group as the link holds it now
     * @return true if nothing was regrouped
     */
    static boolean sameGroup(Group planned, Optional<Group> now) {
        return now.filter(current -> planned.coordinator().equals(current.coordinator())
            && Set.copyOf(planned.members()).equals(Set.copyOf(current.members()))).isPresent();
    }

    /** The group was regrouped (in the Sonos app, say) while the command waited; nothing was written. */
    static Outcome.Failed groupChanged() {
        return new Outcome.Failed(SonosProblems.conflict("The room's group changed while the command waited",
            "group-changed"));
    }

    static Outcome.Failed asleep() {
        return new Outcome.Failed(SonosProblems.offline("The room's speaker is asleep"));
    }

    static Outcome.Failed fixedVolume() {
        return new Outcome.Failed(SonosProblems.conflict("The room's volume is fixed and cannot be changed",
            "fixed-volume"));
    }

    /**
     * Tells whether a failed call certainly changed nothing on the speaker: it answered with a UPnP fault or with
     * 401 or 403, or the connection was never made. A timeout, a reset after the request went out, or an answer
     * that could not be read may have been applied, so they are not.
     *
     * @param failure the failure
     * @return true if the speaker did nothing
     */
    static boolean notDelivered(CallResult.Failure<?> failure) {
        return switch (failure) {
            case CallResult.Refused<?> _, CallResult.ApiDisabled<?> _ -> true;
            case CallResult.Unreachable<?> unreachable -> unreachable.reason() != Reason.RESET;
            case CallResult.TimedOut<?> _, CallResult.BadAnswer<?> _ -> false;
        };
    }

    private static Problem problem(CallResult.Failure<?> failure) {
        return switch (failure) {
            case CallResult.Refused<?> refused -> refusal(refused);
            case CallResult.Unreachable<?> unreachable -> withReason(
                SonosProblems.offline("The speaker could not be reached"),
                unreachable.reason().name().toLowerCase(Locale.ROOT).replace('_', '-'));
            case CallResult.TimedOut<?> _ -> new Problem(ProblemType.DEVICE_TIMEOUT, "Device timeout",
                "The speaker did not answer in time", Map.of());
            case CallResult.ApiDisabled<?> _ -> SonosProblems.apiDisabled(
                "The speaker refuses the service; see docs/SETUP.md");
            case CallResult.BadAnswer<?> bad -> bad.reason() == BadReason.CONNECTION_RESET
                ? withReason(deviceError("The speaker's answer was lost"), "connection-reset")
                : deviceError("The speaker's answer could not be used");
        };
    }

    private static Problem refusal(CallResult.Refused<?> refused) {
        return switch (refused.refusal()) {
            case NOT_AVAILABLE_NOW -> notAvailable();
            case NOT_COORDINATOR_OR_UNPLAYABLE -> loadsContent(refused.step()) ? unplayable() : notAvailable();
            case UNPLAYABLE -> unplayable();
            case INVALID_ARGS -> deviceError("The speaker rejected the request");
            case OTHER -> deviceError("UPnP fault " + refused.code());
        };
    }

    private static boolean loadsContent(Step step) {
        return step == Step.SET_URI || step == Step.ADD_TO_QUEUE;
    }

    private static Problem notAvailable() {
        return SonosProblems.conflict(
            "The speaker cannot do that now, for example next on radio or pause with nothing playing",
            "not-available");
    }

    private static Problem unplayable() {
        return SonosProblems.conflict("The speaker cannot play this: a music service may need signing in again, "
            + "or the stream's format is not supported", "unplayable");
    }

    private static Problem deviceError(String detail) {
        return new Problem(ProblemType.DEVICE_ERROR, "Device error", detail, Map.of());
    }

    private static Problem withReason(Problem problem, String reason) {
        Map<String, String> extensions = new LinkedHashMap<>(problem.extensions());
        extensions.put(REASON, reason);
        return new Problem(problem.type(), problem.title(), problem.detail(), extensions);
    }

    private static Problem withContext(Problem problem, Map<String, String> context) {
        Map<String, String> extensions = new LinkedHashMap<>(problem.extensions());
        extensions.putAll(context);
        return new Problem(problem.type(), problem.title(), problem.detail(), extensions);
    }

    private static Problem withStep(Problem problem, String failedStep) {
        Map<String, String> extensions = new LinkedHashMap<>(problem.extensions());
        extensions.put(FAILED_STEP, failedStep);
        return new Problem(problem.type(), problem.title(), problem.detail(), extensions);
    }

    /** Whether a transport state is one that a play-or-pause pauses. */
    static boolean isPlaying(Object state) {
        return state == TransportState.PLAYING || state == TransportState.TRANSITIONING;
    }
}
