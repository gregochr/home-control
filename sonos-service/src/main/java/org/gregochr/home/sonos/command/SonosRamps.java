package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.OptionalLong;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.RampView;
import org.gregochr.home.platform.core.state.CancelReason;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomStates;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds the ramps that cover a room, the ramp installed on the room itself or on another room of its group that
 * tracks it as a member (docs/STEP-9.md 2.4), and cancels them for a command that writes the room from outside the
 * ramp: a set-volume, a group volume, a play's volume, or a pause. A command on the ramp's own room is handled by the
 * queue ({@code onRamp}); the commands here are the ones that run on another room's queue.
 */
final class SonosRamps {

    private static final Logger LOG = LoggerFactory.getLogger(SonosRamps.class);

    /**
     * The longest a command waits for the cancel of a ramp that covers the room it is about to write. The cancel
     * finishes when the point that was running has, and a point is a few speaker calls, each bounded by
     * {@link Run#CALL_LIMIT}; five seconds is that one call's limit, so a point stuck on a slow speaker holds the
     * command no longer than a call of its own would. After it the command goes on and the cancel completes by
     * itself: the ramp's own writes are fenced the moment the cancel is made, so waiting longer buys no safety.
     */
    static final Duration CANCEL_WAIT = Run.CALL_LIMIT;

    private final RoomStates states;

    SonosRamps(RoomStates states) {
        this.states = states;
    }

    /**
     * The ramps that track a room, installed on any room but the one the command runs on, whose own ramp the queue
     * handles through {@code onRamp}.
     *
     * @param ledger the queues' ledger
     * @param member the room that is written
     * @param commandRoom the room the command is queued on
     * @return the ramps, each with the resource it is installed on
     */
    List<RampView> covering(CommandLedger ledger, ResourceId member, ResourceId commandRoom) {
        List<RampView> found = new ArrayList<>();
        for (Catalogue.RoomEntry room : states.catalogue().rooms()) {
            ResourceId resource = room.resource();
            if (!resource.equals(commandRoom)) {
                Optional<RampView> ramp = ledger.ramp(resource);
                ramp.filter(view -> view.bases().containsKey(member)).ifPresent(found::add);
            }
        }
        return found;
    }

    /**
     * Cancels every ramp on another room that tracks the room, and waits for each cancel to land, for a bounded time,
     * holding no lock: the queue's lock ranks last, but a device lock held across this wait would be held for a
     * worker that may itself be waiting for it.
     *
     * <p>Only a ramp accepted before the command is cancelled (the acceptance sequence, never the time the command
     * runs): an older command that runs after a newer ramp has started leaves it alone, and so does a write it makes.
     *
     * <p>The cancelled outcome's {@code byCommandId} is the running command: every cancel made here is made by a
     * command (a set-volume, a group volume, a play or a pause). A cancel made by no command, such as a regroup
     * noticed at a point, leaves it null.
     *
     * @param ledger the queues' ledger
     * @param member the room that is about to be written from outside the ramp
     * @param run the command that writes it, which is the one that cancels
     * @param reason why the ramp ends
     * @throws InterruptedException if the thread is interrupted while it waits
     */
    void cancelCovering(CommandLedger ledger, ResourceId member, Run run, CancelReason reason)
        throws InterruptedException {
        List<CompletableFuture<Void>> pending = new ArrayList<>();
        for (RampView view : covering(ledger, member, run.room().resource())) {
            pending.add(ledger.cancelInstalledRamp(view.resource(), view.id(), reason, run.command().id(),
                OptionalLong.of(run.command().sequence())));
        }
        for (CompletableFuture<Void> future : pending) {
            await(future, CANCEL_WAIT);
        }
    }

    /**
     * Cancels the ramp on the command's own room, and every ramp on another room that tracks it, for a command that
     * found out only when it ran that it writes the room from outside the ramp (a play-or-pause that paused).
     *
     * @param ledger the queues' ledger
     * @param run the command, which is the one that cancels
     * @param reason why the ramps end
     * @throws InterruptedException if the thread is interrupted while it waits
     */
    void cancelAll(CommandLedger ledger, Run run, CancelReason reason) throws InterruptedException {
        Optional<RampView> own = ledger.ramp(run.room().resource());
        CompletableFuture<Void> mine = own.isPresent()
            ? ledger.cancelInstalledRamp(run.room().resource(), own.get().id(), reason, run.command().id(),
                OptionalLong.of(run.command().sequence()))
            : CompletableFuture.completedFuture(null);
        cancelCovering(ledger, run.room().resource(), run, reason);
        await(mine, CANCEL_WAIT);
    }

    static void await(CompletableFuture<Void> future, Duration patience) throws InterruptedException {
        try {
            future.get(patience.toNanos(), TimeUnit.NANOSECONDS);
        } catch (ExecutionException e) {
            LOG.warn("A ramp cancel failed: {}", e.getCause().toString());
        } catch (TimeoutException e) {
            LOG.warn("A ramp cancel did not finish within {}", patience);
        }
    }
}
