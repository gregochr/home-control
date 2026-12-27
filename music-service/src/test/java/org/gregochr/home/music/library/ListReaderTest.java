package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.List;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Test;

import ch.qos.logback.classic.Level;

/** A change is used once two reads running are the same, and the loop is watched. */
class ListReaderTest {

    private static final Duration PERIOD = Duration.ofSeconds(3);

    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final LivenessRegistry liveness = new LivenessRegistry();
    private final Deque<FileRead> reads = new ArrayDeque<>();
    private final List<FileRead> settled = new ArrayList<>();
    private FileRead last = FileRead.failed(ProblemReason.MISSING);
    private int readCount;
    private Supplier<FileRead> file = () -> {
        readCount++;
        last = reads.isEmpty() ? last : reads.poll();
        return last;
    };

    private ListReader reader() {
        return new ListReader(() -> file.get(), settled::add, scheduler, clock.ticker(), PERIOD, liveness);
    }

    private void script(String... texts) {
        for (String text : texts) {
            reads.add(Lists.read(text));
        }
    }

    private Liveness health() {
        return liveness.evaluate().checks().get(ListReader.CHECK);
    }

    @Test
    void theFirstReadIsAtOnceAndIsNotUsedUntilASecondAgrees() {
        script("a");
        reader().start();

        scheduler.advance(Duration.ZERO);
        assertThat(readCount).isEqualTo(1);
        assertThat(settled).isEmpty();

        scheduler.advance(PERIOD);
        assertThat(settled).containsExactly(Lists.read("a"));
    }

    @Test
    void aHalfSavedFileIsNotTaken() {
        script("a", "a", "b-half", "b-whole", "b-whole");
        reader().start();

        scheduler.advance(PERIOD.multipliedBy(4));

        assertThat(settled).containsExactly(Lists.read("a"), Lists.read("b-whole"));
    }

    @Test
    void aSettledReadingIsHandedOnOnceAndAFlickerBackToItIsNotANewOne() {
        script("a", "a", "a", "b", "a", "a", "a");
        reader().start();

        scheduler.advance(PERIOD.multipliedBy(6));

        assertThat(settled).containsExactly(Lists.read("a"));
    }

    @Test
    void aFailureIsAReadingThatSettlesTheSameWay() {
        reader().start();

        scheduler.advance(PERIOD);

        assertThat(settled).containsExactly(FileRead.failed(ProblemReason.MISSING));
    }

    @Test
    void nothingIsHandedOnAfterStopAndStartingTwiceReadsOnce() {
        script("a", "a", "b", "b");
        ListReader reader = reader();
        reader.start();
        reader.start();
        assertThat(scheduler.pendingTasks()).isEqualTo(1);
        scheduler.advance(PERIOD);
        reader.stop();
        reader.stop();
        assertThat(scheduler.pendingTasks()).as("the next read is cancelled at once").isZero();

        scheduler.advance(PERIOD.multipliedBy(5));

        assertThat(settled).containsExactly(Lists.read("a"));
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void afterAStalledReadTheNextIsStillAPeriodLaterSoAHalfSavedFileIsNotTaken() {
        List<Long> startedAt = new ArrayList<>();
        List<Long> endedAt = new ArrayList<>();
        long[] saveEnds = new long[1];
        file = () -> {
            long now = clock.ticker().getAsLong();
            startedAt.add(now);
            if (startedAt.size() == 1) {
                // Held up for ten periods, then half of a save is read; the save ends half a period later.
                clock.advance(PERIOD.multipliedBy(10));
                long end = clock.ticker().getAsLong();
                saveEnds[0] = end + PERIOD.dividedBy(2).toNanos();
                endedAt.add(end);
                return Lists.read("half");
            }
            endedAt.add(now);
            return Lists.read(now < saveEnds[0] ? "half" : "whole");
        };
        reader().start();

        scheduler.advance(PERIOD.multipliedBy(20));

        assertThat(settled).containsExactly(Lists.read("whole"));
        for (int read = 1; read < startedAt.size(); read++) {
            assertThat(Duration.ofNanos(startedAt.get(read) - endedAt.get(read - 1))).isGreaterThanOrEqualTo(PERIOD);
        }
    }

    @Test
    void aReadingThatCouldNotBeHandedOnIsOfferedAgain() {
        script("a");
        List<FileRead> offered = new ArrayList<>();
        ListReader reader = new ListReader(() -> file.get(), read -> {
            offered.add(read);
            if (offered.size() == 1) {
                throw new IllegalStateException("not now");
            }
        }, scheduler, clock.ticker(), PERIOD, liveness);
        reader.start();

        scheduler.advance(PERIOD.multipliedBy(5));

        assertThat(offered).containsExactly(Lists.read("a"), Lists.read("a"));
    }

    @Test
    void afterAHandOverThatThrewTheFileBeforeItIsOfferedAgain() {
        script("b", "b", "a", "a", "b", "b");
        List<FileRead> offered = new ArrayList<>();
        ListReader reader = new ListReader(() -> file.get(), read -> {
            offered.add(read);
            if (offered.size() == 2) {
                throw new IllegalStateException("part way");
            }
        }, scheduler, clock.ticker(), PERIOD, liveness);
        reader.start();

        scheduler.advance(PERIOD.multipliedBy(6));

        assertThat(offered).containsExactly(Lists.read("b"), Lists.read("a"), Lists.read("b"));
    }

    @Test
    void aReadLeftOverFromBeforeAStopDoesNotMakeASecondLoop() {
        ListReader reader = reader();
        file = () -> {
            readCount++;
            if (readCount == 1) {
                reader.stop();
                reader.start();
            }
            return Lists.read("a");
        };
        reader.start();

        scheduler.advance(Duration.ZERO);

        assertThat(scheduler.pendingTasks()).isEqualTo(1);
    }

    @Test
    void aReadInHandWhenStopIsCalledIsNotUsed() {
        script("a");
        ListReader reader = reader();
        file = () -> {
            readCount++;
            if (readCount == 2) {
                reader.stop();
            }
            return Lists.read("a");
        };
        reader.start();

        scheduler.advance(PERIOD);

        assertThat(readCount).isEqualTo(2);
        assertThat(settled).isEmpty();
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aReadThatThrowsIsLoggedAndTheLoopGoesOn() {
        ListReader reader = reader();
        file = () -> {
            readCount++;
            if (readCount == 2) {
                throw new IllegalStateException("SECRET broken");
            }
            return Lists.read("a");
        };
        try (Logs logs = new Logs(ListReader.class)) {
            reader.start();

            scheduler.advance(PERIOD.multipliedBy(3));

            assertThat(logs.at(Level.ERROR))
                .containsExactly("Reading the list failed error=java.lang.IllegalStateException");
            assertThat(logs.throwables()).isEmpty();
        }
        assertThat(scheduler.failures()).isEmpty();
        assertThat(settled).containsExactly(Lists.read("a"));
    }

    @Test
    void itIsHealthyBeforeItStartsAndWhileReadsFinishAndFailsWhenTheyStop() {
        ListReader reader = reader();
        assertThat(health()).isEqualTo(Liveness.OK);
        reader.start();
        scheduler.advance(PERIOD.multipliedBy(100));
        assertThat(health()).isEqualTo(Liveness.OK);

        clock.advance(Duration.ofSeconds(29));
        assertThat(health()).isEqualTo(Liveness.OK);
        clock.advance(Duration.ofSeconds(1));
        assertThat(health().healthy()).isFalse();
        assertThat(health().reason()).isEqualTo("the list has not been read for 30 s");

        reader.stop();
        assertThat(health()).isEqualTo(Liveness.OK);
    }

    @Test
    void aReadThatIsUnderWayAtAStopSchedulesNoOther() {
        ListReader reader = reader();
        Supplier<FileRead> plain = file;
        file = () -> {
            reader.stop();
            return plain.get();
        };
        reader.start();

        scheduler.advance(Duration.ZERO);

        assertThat(readCount).isEqualTo(1);
        assertThat(scheduler.pendingTasks()).isZero();
    }

    @Test
    void aShortPeriodStillHasThirtySecondsBeforeItFails() {
        new ListReader(() -> file.get(), settled::add, scheduler, clock.ticker(), Duration.ofSeconds(1), liveness)
            .start();

        clock.advance(Duration.ofSeconds(29));
        assertThat(health()).isEqualTo(Liveness.OK);
        clock.advance(Duration.ofSeconds(1));
        assertThat(health().healthy()).isFalse();
    }

    @Test
    void aSlowPeriodIsAllowedTenOfItsOwnBeforeItFails() {
        ListReader reader = new ListReader(() -> file.get(), settled::add, scheduler, clock.ticker(),
            Duration.ofSeconds(60), liveness);
        reader.start();

        clock.advance(Duration.ofSeconds(599));
        assertThat(health()).isEqualTo(Liveness.OK);
        clock.advance(Duration.ofSeconds(1));
        assertThat(health().healthy()).isFalse();
    }
}
