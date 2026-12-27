package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.Reason;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.EnumSource;

/**
 * The guards on the retry of a failure to connect that health did not count. Each is tested on a book of its own,
 * not through the manager, so that it holds whatever the callers do.
 */
class RenewalsUnreachableTest {

    private static final LinkKey KEY = SubHarness.KEY;
    private static final Duration BACKOFF = Duration.ofSeconds(5);

    private final ManualClock clock = new ManualClock();
    private final LinkClocks clocks = new LinkClocks(clock, clock.ticker());
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final PlayerHealth health = new PlayerHealth(player -> { }, clock.ticker());
    private final SubscriptionBook book = new SubscriptionBook();
    private final AtomicInteger silences = new AtomicInteger();
    private final Renewals renewals = new Renewals(null, clocks, TestTimings.normal(), health,
        RenewalsFakes.owner(silences),
        book, null, null, RenewalsFakes.steps(scheduler));

    /** The states of an entry that is not {@code Absent}. */
    private enum Held {
        SUBSCRIBING, ACTIVE, RENEWING
    }

    /** A failure that health does not count: an answer arrived after its call started. */
    private Sent ignored() {
        health.track(KEY.player());
        PlayerHealth.Mark mark = health.mark(KEY.player());
        health.answered(KEY.player(), health.mark(KEY.player()));
        return new Sent(Lease.Start.now(clocks), mark, new GenaResult.Unreachable(Reason.RESET));
    }

    private SubscriptionBook.Entry begin() {
        return book.begin(KEY, new InetSocketAddress(InetAddress.getLoopbackAddress(), 1400), 1, "token", null,
            BACKOFF);
    }

    private void assertUntouched(SubscriptionBook.Entry entry, SubState state) {
        assertThat(entry.state).isSameAs(state);
        assertThat(entry.retryAt).isNull();
        assertThat(entry.backoff).isEqualTo(BACKOFF);
        assertThat(scheduler.pendingTasks()).isZero();
        assertThat(silences).hasValue(0);
        assertThat(book.anySilent()).isFalse();
        // A key refused for the first time says so.
        assertThat(book.silence().refuse(KEY)).isTrue();
    }

    @Test
    void anAbsentEntryOfThatGenerationIsMarkedSilentAndRetried() {
        SubscriptionBook.Entry entry = begin();
        book.absent(entry);

        renewals.unreachable(KEY, entry.generation, ignored());

        assertThat(book.anySilent()).isTrue();
        assertThat(silences).hasValue(1);
        assertThat(entry.retryAt).isNotNull();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
    }

    @ParameterizedTest
    @EnumSource(Held.class)
    void anEntryThatIsNotAbsentIsLeftAloneThoughTheGenerationIsItsOwn(Held held) {
        SubscriptionBook.Entry entry = begin();
        Lease lease = Lease.Start.now(clocks).lasting(Duration.ofMinutes(30));
        entry.state = switch (held) {
            case SUBSCRIBING -> entry.state;
            case ACTIVE -> new SubState.Active("sid", "token", lease);
            case RENEWING -> new SubState.Renewing("sid", "token", lease, false);
        };
        SubState before = entry.state;

        renewals.unreachable(KEY, entry.generation, ignored());

        assertUntouched(entry, before);
    }

    /**
     * Defence in depth: {@link SubscriptionBook#close} empties the book today, so only a book that is written to
     * after it was closed still finds an entry. Nothing may be marked, nor a timer set, even then.
     */
    @Test
    void aClosedBookIsLeftAloneThoughItFindsAnAbsentEntryOfThatGeneration() {
        book.close(clocks, Deadline.after(clock.ticker(), Duration.ofSeconds(1)));
        SubscriptionBook.Entry entry = begin();
        book.absent(entry);
        SubState before = entry.state;

        renewals.unreachable(KEY, entry.generation, ignored());

        assertUntouched(entry, before);
    }
}
