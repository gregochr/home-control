package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * The one place a call aimed at a group's coordinator is made: play, pause, next, previous, the play-or-pause read, a
 * favourite, a stream or an item, a reload's load, and a ramp's pause at its end (an ArchUnit rule keeps every other
 * class from making them).
 * It takes the coordinator's lock C, and then, with C held and after the last lock wait, reads the room's group again
 * and makes the call only if the room is still in the group of the coordinator the lock was taken for.
 *
 * <p>The order under C is fixed, and it is the rule of this class: <strong>first everything that can block, then the
 * final checks, then the send, and nothing runs between the last check and the send.</strong> A regroup is published
 * by the link without any lock, and a cancel lands without C, so a held lock cannot stop the topology changing or a
 * ramp ending. The blocking steps are the locks (T, C, and for a ramp's pause the ramp's queue lock taken by the
 * commit point) and a device read; the final checks are the room's group from the link's cache (a volatile read), a
 * stop the watch has seen ({@link RampStops#seen}, a concurrent map) and, for a direct source, the household read
 * itself, whose answer is the check. None of the checks takes a lock, a monitor or a queue turn. A play-or-pause reads
 * the speaker's state first (a blocking call), so the group is checked again after that read, and then the pause or
 * play is the next thing that happens. A command that adds a wait between a check and the send breaks the rule.
 *
 * <p>A pause that has waited longer than a relative command may is judged by {@link LatePause} among the final checks,
 * against the group just read: if a later wish for music covers that group, nothing is sent.
 *
 * <p>When the room has moved to another coordinator the call is made on the new one, up to {@code hops} coordinators,
 * and a room that keeps moving ends the command {@code group-changed}; a room that has left the topology, or whose
 * group has no coordinator that can be reached, ends it {@code gone} or {@code no-coordinator}, as every command does.
 * There are two sources for the re-check: the link's cache, for a first send, and a direct read of the household, for
 * the retry after a speaker refused (a refusal proves the cache stale, so it cannot be believed again). <strong>Every
 * check of a run uses the run's source</strong>: the check after each lock wait, the one after a play-or-pause's state
 * read, and the re-resolution at each hop (which reads again under the new coordinator's lock). A direct check is a
 * device read, so it can block: it is placed after every other blocking step of the run and right before the send,
 * and for a play-or-pause it is the read after the state read. A ramp's pause is pinned to the group the end checked,
 * never follows the room anywhere else and is never retried after a refusal here (the end is tried again from the
 * runner), so its checks are always from the cache.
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
     * @param failure why nothing was sent (the room is gone, has no coordinator, kept moving, could not be read, or a
     *     pause was overtaken by a later wish), or null
     * @param sentTo the coordinator the run held when it ended, which is the one a call was sent to if one was (a hold
     *     that followed the room is not on the coordinator it started with), or null when no coordinator was held
     * @param <R> what the call returns
     */
    record Result<R>(R value, Outcome.Executed failure, PlayerId sentTo) {

        Result(R value, Outcome.Executed failure) {
            this(value, failure, null);
        }
    }

    /** What a ramp's pause came to: the answer, or why nothing was paused. */
    enum Skipped {
        /** A pause was sent. */
        NONE,
        /** The room was seen stopped since an earlier try. */
        STOPPED,
        /** The ramp was cancelled before the commit point, so it is not paused. */
        COMMIT_REFUSED,
        /** The commit point was taken (or already had been) and then the group was not the planned one. */
        REGROUPED,
        /** The commit point was taken (or already had been) and then a member was found written since the base. */
        OVERRIDDEN
    }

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

    /** What runs on the coordinator, with its lock held and the room confirmed in its group. */
    @FunctionalInterface
    private interface OnCoordinator<R> {

        Step<R> run(Group group);
    }

    /** One re-check: what was sent, or why nothing was, or the coordinator to try instead. */
    private record Step<R>(R value, Outcome.Executed failure, PlayerId moved) {

        static <R> Step<R> sent(R value) {
            return new Step<>(value, null, null);
        }

        static <R> Step<R> failed(Outcome.Executed failure) {
            return new Step<>(null, failure, null);
        }

        static <R> Step<R> movedTo(PlayerId coordinator) {
            return new Step<>(null, null, coordinator);
        }
    }

    /** Told of each command's call as it goes to the speaker: what is really sent. */
    @FunctionalInterface
    interface Sending {

        /** For a hold that sends no play or pause of anyone's asking: a reload is no one's press. */
        Sending NONE = (run, coordinator, music) -> { };

        /**
         * A call is about to go out: a play, a move on or something new to play asks for music, a pause for silence.
         */
        void note(Run run, PlayerId coordinator, boolean music);
    }

    private final HouseholdLocks locks;
    private final SonosTransport transport;

    private final Sending acting;

    /** Holds for what sends no play, pause or stop of anyone's asking: a reload. */
    CoordinatorHold(HouseholdLocks locks, SonosTransport transport) {
        this(locks, transport, Sending.NONE);
    }

    CoordinatorHold(HouseholdLocks locks, SonosTransport transport, Sending acting) {
        this.locks = locks;
        this.transport = transport;
        this.acting = acting;
    }

    /**
     * A transport command on the room's coordinator.
     *
     * @param run the command
     * @param first the coordinator read before the wait
     * @param source where the group is read from once the lock is held
     * @param deadline when to stop waiting for each lock
     * @param action what to do
     * @param pausing told when a play-or-pause chooses to pause
     * @return the speaker's answer, or why nothing was sent
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if a lock is not free in time
     */
    Result<CallResult<Void>> transport(Run run, PlayerId first, Source source, Deadline deadline,
                                       TransportSpec.Action action, Sending pausing)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        return hold(run, first, source, deadline,
            group -> sendTransport(run, action, source, group, pausing));
    }

    /**
     * A play of a favourite, a stream or an item on the room's coordinator. The marker of what was played is recorded
     * with C still held, so plays that share a coordinator leave their markers in the order of their calls.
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
        return hold(run, first, source, deadline,
            group -> Step.sent(sendPlay(run, spec, group.coordinator(), mark)));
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

    /** The reload's one send; call it only after its final checks, with the coordinator's lock held. */
    CallResult<Void> load(Run run, PlayerId coordinator, Favourite favourite, String relayUri, boolean play) {
        return transport.load(coordinator, favourite, relayUri, play, run::callDeadline);
    }

    /** A reload's second Play, after one that failed; the caller holds C and has just read the speaker. */
    CallResult<Void> resume(Run run, PlayerId coordinator) {
        return transport.play(coordinator, run.callDeadline());
    }

    /** A reload's clearing of a relay address nothing stands behind; the caller holds C. */
    CallResult<Void> clear(Run run, PlayerId coordinator) {
        return transport.clear(coordinator, run.callDeadline());
    }

    /**
     * A ramp's pause at its end, pinned to the group the end checked. Under C: first a pre-check that waits for
     * nothing (the group read again from the cache, and a pause the user has made moot, the room having been seen
     * stopped since an earlier try went out): a group that changed while the end waited for C ends the ramp
     * {@code external-change}, as before, with no commit. Then the blocking step: the commit point, which takes the
     * ramp's queue lock, so a ramp cancelled meanwhile is not paused. Then the final checks, which wait for nothing:
     * the group again, then the stops, then the overrides; and then the pause, with nothing between. Only a change
     * caught by these final checks, in the short window of the commit, is past the point where the ramp can be
     * cancelled, so the ramp ends as done with no pause ({@link Skipped#REGROUPED}, {@link Skipped#OVERRIDDEN}). A
     * pause the speaker refuses is returned as it is and never followed to another coordinator.
     *
     * @param run the ramp's queue command
     * @param planned the group the end checked
     * @param stopped asked with C held, before the commit and again after it, without waiting: the room was seen
     *     stopped since the first try, so a second pause is not the ramp's to make
     * @param commit asked with C held, first (it can block on the ramp's queue lock): takes the commit point; false if
     *     the ramp was cancelled meanwhile
     * @param overridden asked with C held, last of the final checks, without waiting: a member the ramp tracks has been
     *     written by a command newer than the ramp's base for it. A set-volume cannot cancel a ramp past its commit
     *     point, so it writes, and the pause is then not the ramp's to make. Its reads are found before the lock is
     *     taken, so it waits for nothing
     * @return what the pause came to, or a failure (as a regroup) if the group had already changed before the commit
     * @throws InterruptedException if interrupted while waiting
     * @throws HouseholdLocks.LockWaitException if the lock is not free in time
     */
    Result<Paused> pause(Run run, Group planned, BooleanSupplier stopped, BooleanSupplier commit,
                         BooleanSupplier overridden) throws InterruptedException, HouseholdLocks.LockWaitException {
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
            if (!DeviceOutcomes.sameGroup(planned, cached(run))) {
                return new Result<>(new Paused(Skipped.REGROUPED, null), null);
            }
            if (stopped.getAsBoolean()) {
                return new Result<>(new Paused(Skipped.STOPPED, null), null);
            }
            if (overridden.getAsBoolean()) {
                return new Result<>(new Paused(Skipped.OVERRIDDEN, null), null);
            }
            return new Result<>(new Paused(Skipped.NONE, pause(run, coordinator)), null);
        });
    }

    private <R> Result<R> hold(Run run, PlayerId first, Source source, Deadline deadline, OnCoordinator<R> body)
        throws InterruptedException, HouseholdLocks.LockWaitException {
        PlayerId on = first;
        for (int hop = 0; hop < source.hops; hop++) {
            PlayerId held = on;
            Step<R> step = locks.underCoordinator(held, deadline, () -> recheck(run, source, held, body));
            if (step.moved() == null) {
                return new Result<>(step.value(), step.failure(), held);
            }
            on = step.moved();
        }
        return new Result<>(null, DeviceOutcomes.groupChanged());
    }

    /** With C held: read the group, and send only if the room is still on this coordinator. */
    private <R> Step<R> recheck(Run run, Source source, PlayerId held, OnCoordinator<R> body) {
        return judge(run, source, held, body);
    }

    /**
     * Reads the room's group from the run's source and judges it: a way to send on {@code held}, the coordinator to go
     * to, or why there is none. Every check of a run goes through here, so a run never reads the group from a source
     * other than the one it selected (a direct run never falls back to the cache, which a refusal proved stale).
     */
    private <R> Step<R> judge(Run run, Source source, PlayerId held, OnCoordinator<R> body) {
        CallResult<Optional<Group>> read = source == Source.CACHE ? new CallResult.Ok<>(cached(run)) : readGroup(run);
        return switch (read) {
            case CallResult.Ok<Optional<Group>> ok -> judge(ok.value(), held, body);
            case CallResult.Failure<Optional<Group>> failure -> Step.failed(DeviceOutcomes.failed(failure));
        };
    }

    /** The group as just read: a way to send on {@code held}, or the coordinator to go to, or why there is none. */
    private static <R> Step<R> judge(Optional<Group> group, PlayerId held, OnCoordinator<R> body) {
        Optional<Outcome.Failed> unusable = DeviceOutcomes.unusable(group);
        if (unusable.isPresent()) {
            return Step.failed(unusable.get());
        }
        PlayerId current = group.get().coordinator();
        return current.equals(held) ? body.run(group.get()) : Step.movedTo(current);
    }

    /** The room's coordinator as a fresh read has it, if that is not the one that refused a play. */
    Optional<PlayerId> movedCoordinator(Run run, PlayerId old) {
        return readGroup(run) instanceof CallResult.Ok<Optional<Group>> ok
            ? ok.value().map(Group::coordinator).filter(current -> !current.equals(old))
            : Optional.empty();
    }

    private Optional<Group> cached(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()));
    }

    /** The room's group as a direct read of the household has it. */
    private CallResult<Optional<Group>> readGroup(Run run) {
        return transport.readTopology(run.room().player(), run.callDeadline())
            .map(topology -> topology.groupOf(run.room().player()));
    }

    private Step<CallResult<Void>> sendTransport(Run run, TransportSpec.Action action, Source source,
                                                 Group group, Sending pausing) {
        PlayerId coordinator = group.coordinator();
        return switch (action) {
            case PLAY -> Step.sent(play(run, coordinator));
            case PAUSE -> pauseUnlessOvertaken(run, group);
            case NEXT -> Step.sent(asking(run, coordinator).next(coordinator, run.callDeadline()));
            case PREVIOUS -> Step.sent(asking(run, coordinator).previous(coordinator, run.callDeadline()));
            case PLAYPAUSE -> playOrPause(run, source, coordinator, pausing);
        };
    }

    /** The final check of a pause, which waits for nothing: overtaken by a later wish, it sends nothing. */
    private Step<CallResult<Void>> pauseUnlessOvertaken(Run run, Group group) {
        Optional<Outcome.Executed> instead = run.givesWay().apply(group);
        return instead.isPresent() ? Step.failed(instead.get())
            : Step.sent(pause(run, group.coordinator()));
    }

    /**
     * Reads the speaker's state, which is a blocking call, so the room's group is read again after it, from the run's
     * own source, and the pause or play follows at once: the check made before the read was not the final one. For a
     * direct run that read is a device read, and so a blocking step too; it is the last one, after the state read and
     * right before the send, so nothing waits between it and the send.
     */
    private Step<CallResult<Void>> playOrPause(Run run, Source source, PlayerId coordinator, Sending pausing) {
        var state = transport.transportInfo(coordinator, run.callDeadline());
        if (!(state instanceof CallResult.Ok<?> ok)) {
            return Step.sent(state.flatMap(read -> new CallResult.Ok<>(null)));
        }
        return judge(run, source, coordinator, current -> {
            PlayerId held = current.coordinator();
            if (DeviceOutcomes.isPlaying(ok.value())) {
                pausing.note(run, held, false);
                return Step.sent(pause(run, held));
            }
            return Step.sent(play(run, held));
        });
    }

    /** The speakers, as one is about to be asked for music: noted before the call goes out. */
    private SonosTransport asking(Run run, PlayerId coordinator) {
        acting.note(run, coordinator, true);
        return transport;
    }

    private CallResult<Void> play(Run run, PlayerId coordinator) {
        return asking(run, coordinator).play(coordinator, run.callDeadline());
    }

    private CallResult<Void> pause(Run run, PlayerId coordinator) {
        acting.note(run, coordinator, false);
        return transport.pause(coordinator, run.callDeadline());
    }

    private CallResult<FavouritePlay> sendPlay(Run run, PlaySpec spec, PlayerId coordinator, PlayMark mark) {
        acting.note(run, coordinator, true);
        mark.begin(coordinator);
        CallResult<FavouritePlay> played = null;
        try {
            played = sent(run, spec, coordinator, mark);
            return played;
        } finally {
            mark.end(coordinator, played);
        }
    }

    private CallResult<FavouritePlay> sent(Run run, PlaySpec spec, PlayerId coordinator, PlayMark mark) {
        return switch (spec) {
            case FavouriteSpec favourite -> {
                if (mark.relay() == null) {
                    yield noted(mark, coordinator, spec,
                        transport.playFavourite(coordinator, favourite.favouriteId(), run::callDeadline));
                }
                // The note is made before the gate is let go, so shutdown's hand-back sees the room.
                yield mark.gated(coordinator,
                    () -> noted(mark, coordinator, spec, transport.playFavourite(coordinator,
                        favourite.favouriteId(), mark.relay(), run::callDeadline)),
                    () -> noted(mark, coordinator, spec,
                        transport.playFavourite(coordinator, favourite.favouriteId(), run::callDeadline)));
            }
            case StreamSpec stream -> noted(mark, coordinator, spec,
                transport.playStream(coordinator, stream.stream(), run::callDeadline)
                    .map(started -> FavouritePlay.played(stream.stream().uri())));
            case ItemSpec item -> item.isStation() ? sendStation(run, spec, coordinator, mark)
                : noted(mark, coordinator, spec,
                    transport.playItem(coordinator, item.target(), run::addDeadline, run::callDeadline)
                        .map(started -> FavouritePlay.played(item.uri())));
        };
    }

    /** As a favourite's play, but of a station, which needs no browse. */
    private CallResult<FavouritePlay> sendStation(Run run, PlaySpec spec, PlayerId coordinator, PlayMark mark) {
        Favourite station = mark.station();
        if (mark.relay() == null) {
            return noted(mark, coordinator, spec,
                transport.playStation(coordinator, station, null, run::callDeadline));
        }
        return mark.gated(coordinator,
            () -> noted(mark, coordinator, spec,
                transport.playStation(coordinator, station, mark.relay(), run::callDeadline)),
            () -> noted(mark, coordinator, spec,
                transport.playStation(coordinator, station, null, run::callDeadline)));
    }

    private static CallResult<FavouritePlay> noted(PlayMark mark, PlayerId coordinator, PlaySpec spec,
                                                   CallResult<FavouritePlay> result) {
        if (result instanceof CallResult.Ok<FavouritePlay> ok && ok.value().kind() == FavouritePlay.Kind.PLAYED) {
            mark.played(coordinator, spec, ok.value());
        }
        return result;
    }
}
