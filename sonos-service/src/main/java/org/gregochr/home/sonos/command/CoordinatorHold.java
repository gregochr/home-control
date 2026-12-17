package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;

/**
 * The one place a call aimed at a group's coordinator is made: play, pause, next, previous, the play-or-pause read, a
 * favourite or a stream, and a ramp's pause at its end (an ArchUnit rule keeps every other class from making them).
 * It takes the coordinator's lock C, and then, with C held and after the last lock wait, reads the room's group again
 * and makes the call only if the room is still in the group of the coordinator the lock was taken for.
 *
 * <p>A regroup is published by the link without any lock, so a held lock cannot stop the topology changing. What
 * keeps the call on the right group is that <strong>nothing waits between the final re-check and the send</strong>:
 * the check and the call are one step of this class, with no lock taken and no other call made between them (a play
 * or pause that follows a read of the speaker's state, as a play-or-pause does, is still one send). A command that
 * adds a wait between them breaks the rule.
 *
 * <p>When the room has moved to another coordinator the call is made on the new one, up to {@code hops} coordinators,
 * and a room that keeps moving ends the command {@code group-changed}; a room that has left the topology, or whose
 * group has no coordinator that can be reached, ends it {@code gone} or {@code no-coordinator}, as every command does.
 * There are two sources for the re-check: the link's cache, for a first send, and a direct read of the household, for
 * the retry after a speaker refused (a refusal proves the cache stale, so it cannot be believed again). A ramp's pause
 * is pinned to the group the end checked and never follows the room anywhere else.
 */
final class CoordinatorHold {

    /** Where the room's group is read from, once the lock is held. */
    enum Source {
        /** The link's cache, for a first send. */
        CACHE(3),
        /** A direct read of the household, for the retry after a refusal. */
        DIRECT(2);

        private final int hops;

        Source(int hops) {
            this.hops = hops;
        }
    }

    /**
     * What a send came to.
     *
     * @param value what the speaker answered, or null if nothing was sent
     * @param failure why nothing was sent (the room is gone, has no coordinator, kept moving, or could not be read), or
     *     null
     * @param <R> what the call returns
     */
    record Result<R>(R value, Outcome.Failed failure) {
    }

    /** What a ramp's pause came to: the answer, or why nothing was paused. */
    enum Skipped { NONE, STOPPED, COMMIT_REFUSED }

    /**
     * What a ramp's pause came to.
     *
     * @param skipped why nothing was paused, or {@code NONE} if a pause was sent
     * @param call the speaker's answer when one was sent, else null
     */
    record Paused(Skipped skipped, CallResult<Void> call) {

        /** The failure the pause came to, or null. */
        Outcome.Failed failure() {
            return call instanceof CallResult.Failure<Void> failure ? DeviceOutcomes.failed(failure) : null;
        }
    }

    /** What marks a played favourite or stream in the state, called with C held after a play that started. */
    @FunctionalInterface
    interface PlayMark {

        void played(PlayerId coordinator, PlaySpec spec, String uri);
    }

    /** What runs on the coordinator, with its lock held and the room confirmed in its group. */
    @FunctionalInterface
    private interface OnCoordinator<R> {

        R run(PlayerId coordinator);
    }

    /** One re-check: a way forward, or why there is none. */
    private record Step<R>(R value, Outcome.Failed failure, PlayerId moved) {
    }

    /** What the group read came to. */
    private record Look(Optional<Group> group, Outcome.Failed failure) {
    }

    private final HouseholdLocks locks;
    private final SonosTransport transport;

    CoordinatorHold(HouseholdLocks locks, SonosTransport transport) {
        this.locks = locks;
        this.transport = transport;
    }

    /**
     * A transport command on the room's coordinator.
     *
     * @param run the command
     * @param first the coordinator read before the wait
     * @param source where the group is read from once the lock is held
     * @param deadline when to stop waiting for each lock
     * @param action what to do
     * @param paused set when a play-or-pause chose to pause
     * @return the speaker's answer, or why nothing was sent
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if a lock is not free in time
     */
    Result<CallResult<Void>> transport(Run run, PlayerId first, Source source, Deadline deadline,
                                       TransportSpec.Action action, AtomicBoolean paused)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        return hold(run, first, source, deadline, coordinator -> sendTransport(run, action, coordinator, paused));
    }

    /**
     * A play of a favourite or a stream on the room's coordinator. The marker of what was played is recorded with C
     * still held, so plays that share a coordinator leave their markers in the order of their calls.
     *
     * @param run the command
     * @param first the coordinator read before the wait
     * @param source where the group is read from once the lock is held
     * @param deadline when to stop waiting for each lock
     * @param spec what to play
     * @param mark records what was played
     * @return the speaker's answer, or why nothing was sent
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if a lock is not free in time
     */
    Result<CallResult<FavouritePlay>> play(Run run, PlayerId first, Source source, Deadline deadline, PlaySpec spec,
                                           PlayMark mark) throws InterruptedException,
        HouseholdLocks.LockWaitException {
        return hold(run, first, source, deadline, coordinator -> sendPlay(run, spec, coordinator, mark));
    }

    /**
     * A play for a caller that already holds C under T for writing, in the same hold that read the household
     * directly and regrouped it: nothing waits between that read and the call, and no other thread can take C or T.
     *
     * @param run the command
     * @param coordinator the coordinator the write phase ended with
     * @param spec what to play
     * @param mark records what was played
     * @return the speaker's answer
     */
    CallResult<FavouritePlay> playHeld(Run run, PlayerId coordinator, PlaySpec spec, PlayMark mark) {
        return sendPlay(run, spec, coordinator, mark);
    }

    /**
     * A ramp's pause at its end, pinned to the group the end checked: with C held the group is read again, and a
     * group that is not the one the end checked is not paused. Then, still with nothing between, a pause the user has
     * made moot (the room was seen stopped since an earlier try went out) is not sent, and the commit point is taken;
     * only then is the pause sent. A pause the speaker refuses is returned as it is and never followed to another
     * coordinator.
     *
     * @param run the ramp's queue command
     * @param planned the group the end checked
     * @param stopped asked with C held: the room was seen stopped since the first try, so a second pause is not the
     *     ramp's to make
     * @param commit asked with C held, last: takes the commit point; false if the ramp was cancelled meanwhile
     * @return what the pause came to, or a failure (as a regroup) if the group is no longer the planned one
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if the lock is not free in time
     */
    Result<Paused> pause(Run run, Group planned, BooleanSupplier stopped, BooleanSupplier commit)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        PlayerId coordinator = planned.coordinator();
        return locks.underCoordinator(coordinator, run.lockDeadline(), () -> {
            if (!DeviceOutcomes.sameGroup(planned, cached(run))) {
                return new Result<>(null, DeviceOutcomes.groupChanged());
            }
            if (stopped.getAsBoolean()) {
                return new Result<>(new Paused(Skipped.STOPPED, null), null);
            }
            if (!commit.getAsBoolean()) {
                return new Result<>(new Paused(Skipped.COMMIT_REFUSED, null), null);
            }
            return new Result<>(new Paused(Skipped.NONE, transport.pause(coordinator, run.callDeadline())), null);
        });
    }

    private <R> Result<R> hold(Run run, PlayerId first, Source source, Deadline deadline, OnCoordinator<R> body)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        PlayerId on = first;
        for (int hop = 0; hop < source.hops; hop++) {
            PlayerId held = on;
            Step<R> step = locks.underCoordinator(held, deadline, () -> recheck(run, source, held, body));
            if (step.moved() == null) {
                return new Result<>(step.value(), step.failure());
            }
            on = step.moved();
        }
        return new Result<>(null, DeviceOutcomes.groupChanged());
    }

    /** With C held: read the group, and send only if the room is still on this coordinator. */
    private <R> Step<R> recheck(Run run, Source source, PlayerId held, OnCoordinator<R> body) {
        Look look = source == Source.CACHE ? new Look(cached(run), null) : direct(run);
        if (look.failure() != null) {
            return new Step<>(null, look.failure(), null);
        }
        Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(look.group());
        if (unusable.isPresent()) {
            return new Step<>(null, unusable.get(), null);
        }
        PlayerId current = look.group().get().coordinator();
        return current.equals(held) ? new Step<>(body.run(held), null, null) : new Step<>(null, null, current);
    }

    private Optional<Group> cached(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }

    private Look direct(Run run) {
        CallResult<Topology> read = transport.readTopology(run.room().player(), run.callDeadline());
        return switch (read) {
            case CallResult.Ok<Topology> ok -> new Look(ok.value().groupOf(run.room().player()), null);
            case CallResult.Failure<Topology> failure -> new Look(Optional.empty(), DeviceOutcomes.failed(failure));
        };
    }

    private CallResult<Void> sendTransport(Run run, TransportSpec.Action action, PlayerId coordinator,
                                           AtomicBoolean paused) {
        return switch (action) {
            case PLAY -> transport.play(coordinator, run.callDeadline());
            case PAUSE -> transport.pause(coordinator, run.callDeadline());
            case NEXT -> transport.next(coordinator, run.callDeadline());
            case PREVIOUS -> transport.previous(coordinator, run.callDeadline());
            case PLAYPAUSE -> transport.transportInfo(coordinator, run.callDeadline()).flatMap(state -> {
                paused.set(isPlaying(state));
                return paused.get() ? transport.pause(coordinator, run.callDeadline())
                    : transport.play(coordinator, run.callDeadline());
            });
        };
    }

    private CallResult<FavouritePlay> sendPlay(Run run, PlaySpec spec, PlayerId coordinator, PlayMark mark) {
        CallResult<FavouritePlay> result = switch (spec) {
            case FavouriteSpec favourite ->
                transport.playFavourite(coordinator, favourite.favouriteId(), run::callDeadline);
            case StreamSpec stream -> transport.playStream(coordinator, stream.stream(), run::callDeadline)
                .map(started -> FavouritePlay.played(stream.stream().uri()));
        };
        if (result instanceof CallResult.Ok<FavouritePlay> ok && ok.value().kind() == FavouritePlay.Kind.PLAYED) {
            mark.played(coordinator, spec, ok.value().uri());
        }
        return result;
    }

    private static boolean isPlaying(TransportState state) {
        return state == TransportState.PLAYING || state == TransportState.TRANSITIONING;
    }
}
