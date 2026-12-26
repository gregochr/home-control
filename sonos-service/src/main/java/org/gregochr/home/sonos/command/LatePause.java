package org.gregochr.home.sonos.command;

import java.time.Duration;
import java.util.Collection;
import java.util.List;
import java.util.Optional;

import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;

/**
 * The rules of a pause that has waited. A pause may wait up to {@link SonosSpec#PAUSE_LIMIT}; once it has waited more
 * than {@link SonosSpec#RELATIVE_LIMIT}, a play, play-or-pause, favourite, stream or item accepted after it for a
 * room of its group is the later wish: the pause sends nothing and ends {@code superseded}, naming that command.
 * Without this a late pause could run while the play pressed after it was dropped as stale, leaving silence.
 *
 * <p>The later wish may be queued behind this pause, or behind whatever holds the lock this pause waits for, so a
 * pause does not sit out its whole lock wait in one piece: it first looks again just past the relative limit, then
 * every {@link #LOOK_AGAIN}.
 */
final class LatePause {

    /** How long one piece of a lock wait lasts, once the pause has waited longer than a relative command may. */
    static final Duration LOOK_AGAIN = Duration.ofSeconds(1);

    /**
     * How far past {@link SonosSpec#RELATIVE_LIMIT} the first piece ends: one tick of the ticker, so that the pause
     * has then waited more than the limit. It must be no more, so that a play pressed just after the pause is not
     * itself stale by the time the pause gives way to it.
     */
    private static final Duration JUST_PAST = Duration.ofNanos(1);

    /** One try at the whole command, waiting for locks no later than the run's lock deadline. */
    @FunctionalInterface
    interface Attempt {

        Outcome.Executed run(Run run) throws InterruptedException, HouseholdLocks.LockWaitException;
    }

    private final CommandCounts counts;
    private final SonosTransport transport;

    LatePause(CommandCounts counts, SonosTransport transport) {
        this.counts = counts;
        this.transport = transport;
    }

    /**
     * How a pause of this group ends instead of being sent: {@code superseded} into the later wish, if it has waited
     * long enough for one to count and there is one; else empty.
     */
    private Optional<Outcome.Executed> instead(Run run, Collection<PlayerId> players) {
        return run.waited().compareTo(SonosSpec.RELATIVE_LIMIT) <= 0 ? Optional.empty()
            : counts.wishAfter(players, run.command().sequence()).map(Outcome.Superseded::new);
    }

    /**
     * Runs a pause, waiting for its locks in pieces and looking before each for a later wish. Each piece leaves the
     * queue for the lock and joins it again, and holds nothing in between. The attempt must let a lock wait end it
     * only while nothing has been sent, as it is tried again from the start.
     */
    Outcome.Executed waiting(Run run, Attempt attempt) throws InterruptedException, HouseholdLocks.LockWaitException {
        Deadline whole = run.lockDeadline();
        while (true) {
            Optional<Outcome.Executed> instead = instead(run, group(run));
            if (instead.isPresent()) {
                return instead.get();
            }
            Duration first = SonosSpec.RELATIVE_LIMIT.minus(run.waited());
            Duration piece = first.isNegative() ? LOOK_AGAIN : first.plus(JUST_PAST);
            try {
                return attempt.run(run.lockingBy(whole.atMost(piece), group -> instead(run, group.members())));
            } catch (HouseholdLocks.LockWaitException e) {
                if (whole.hasPassed()) {
                    throw e;
                }
            }
        }
    }

    private Collection<PlayerId> group(Run run) {
        return transport.topology().flatMap(topology -> topology.groupOf(run.room().player()))
            .<Collection<PlayerId>>map(Group::members)
            .orElseGet(() -> List.of(run.room().player()));
    }
}
