package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.UUID;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;

/** A household lock held from another thread until closed, so that whatever wants it parks; and a command's run. */
final class HeldLock implements AutoCloseable {

    /** What takes the lock. */
    @FunctionalInterface
    interface Take {

        void under(HouseholdLocks locks, Deadline deadline, HouseholdLocks.Body<Boolean> body) throws Exception;
    }

    private final CountDownLatch release = new CountDownLatch(1);

    /**
     * Takes the lock on another thread and returns once it is held.
     *
     * @param locks the household's locks
     * @param take takes the lock and runs the body under it
     * @throws InterruptedException if interrupted while waiting for the lock to be held
     */
    HeldLock(HouseholdLocks locks, Take take) throws InterruptedException {
        CountDownLatch held = new CountDownLatch(1);
        Thread.ofVirtual().start(() -> {
            try {
                take.under(locks, deadline(), () -> {
                    held.countDown();
                    // A test closes this when it is done. The hold must outlast one that waits for its subject to
                    // give up after a real 5 s for this lock, which it observes for the patience plus those 5 s,
                    // so it lasts longer than that however the patience is set.
                    return release.await(TestPatience.PATIENCE.plus(TestPatience.SOCKET).toSeconds(),
                        TimeUnit.SECONDS);
                });
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            } catch (Exception e) {
                throw new IllegalStateException(e);
            }
        });
        assertThat(held.await(TestPatience.PATIENCE.toSeconds(), TimeUnit.SECONDS)).isTrue();
    }

    @Override
    public void close() {
        release.countDown();
    }

    /**
     * A deadline a few seconds ahead on the system clock.
     *
     * @return the deadline
     */
    static Deadline deadline() {
        return Deadline.after(Ticker.system(), Duration.ofSeconds(5));
    }

    /**
     * A queued transport command run for a room of the rig.
     *
     * @param rig the rig
     * @param player the room's player number
     * @return the run
     */
    static Run runFor(SonosRig rig, int player) {
        ResourceId resource = rig.room(player);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), rig.queues.ledger());
        return Run.of(new QueuedCommand(new TransportSpec(TransportSpec.Action.PLAY),
            new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(FakeIds.player(player)).orElseThrow());
    }
}
