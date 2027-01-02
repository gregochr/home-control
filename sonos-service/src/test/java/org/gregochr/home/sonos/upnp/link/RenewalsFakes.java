package org.gregochr.home.sonos.upnp.link;

import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ScheduledHandle;

/** What a {@link Renewals} on a book of its own is given in place of its manager. */
final class RenewalsFakes {

    private RenewalsFakes() {
    }

    /** Counts the changes of silence it is told of. */
    static SubscriptionOwner owner(AtomicInteger silences) {
        return new SubscriptionOwner() {
            @Override
            public Optional<String> callbackBase() {
                return Optional.of(SubHarness.BASE);
            }

            @Override
            public Lane.Sink sinkFor(LinkKey key) {
                return new SubHarness.Sink();
            }

            @Override
            public void fullRead(LinkKey key) {
                // Not of interest.
            }

            @Override
            public long lost(LinkKey key) {
                return Sources.NOT_COUNTED;
            }

            @Override
            public void silenceChanged() {
                silences.incrementAndGet();
            }
        };
    }

    /** Timers go to the manual scheduler; the rest is never reached from here. */
    static Renewals.Steps steps(ManualScheduler scheduler) {
        return new Renewals.Steps() {
            @Override
            public void activate(SubscriptionBook.Entry entry, String token, GenaResult.Granted granted, Sent sent) {
                throw new AssertionError("not reached");
            }

            @Override
            public void fail(SubscriptionBook.Entry entry, boolean retry, Sent answer,
                             List<Runnable> after) {
                throw new AssertionError("not reached");
            }

            @Override
            public void restart(LinkKey key, long generation) {
                throw new AssertionError("not reached");
            }

            @Override
            public void checkInitial(LinkKey key, long generation) {
                throw new AssertionError("not reached");
            }

            @Override
            public ScheduledHandle later(Duration delay, Runnable task) {
                return scheduler.schedule(task, delay);
            }
        };
    }
}
