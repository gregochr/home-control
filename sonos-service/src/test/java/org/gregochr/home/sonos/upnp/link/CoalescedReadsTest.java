package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Executor;
import java.util.function.Consumer;

import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;

class CoalescedReadsTest {

    /** Holds the tasks it is given until a test runs them, so a burst of requests arrives while a read is idle. */
    private static final class Queued implements Executor {
        private final List<Runnable> tasks = new ArrayList<>();

        @Override
        public void execute(Runnable task) {
            tasks.add(task);
        }

        void runAll() {
            while (!tasks.isEmpty()) {
                tasks.remove(0).run();
            }
        }
    }

    private final Queued executor = new Queued();
    private final List<String> reads = new ArrayList<>();
    private Consumer<String> behaviour = reads::add;
    private final CoalescedReads<String> coalesced = new CoalescedReads<>(executor, key -> behaviour.accept(key));

    @Test
    void aBurstOfAHundredRequestsCausesExactlyTwoReads() {
        for (int i = 0; i < 100; i++) {
            coalesced.request("a");
        }
        assertThat(executor.tasks).hasSize(1);
        executor.runAll();
        assertThat(reads).containsExactly("a", "a");
    }

    @Test
    void aSingleRequestCausesOneRead() {
        coalesced.request("a");
        executor.runAll();
        assertThat(reads).containsExactly("a");
    }

    @Test
    void aRequestMadeWhileTheReadRunsCausesOneMoreAndNoMore() {
        behaviour = key -> {
            reads.add(key);
            if (reads.size() == 1) {
                for (int i = 0; i < 50; i++) {
                    coalesced.request("a");
                }
            }
        };
        coalesced.request("a");
        executor.runAll();
        assertThat(reads).containsExactly("a", "a");
    }

    @Test
    void aRequestDuringTheSecondReadCausesAThird() {
        behaviour = key -> {
            reads.add(key);
            if (reads.size() <= 2) {
                coalesced.request("a");
            }
        };
        coalesced.request("a");
        executor.runAll();
        assertThat(reads).containsExactly("a", "a", "a");
    }

    @Test
    void keysAreIndependent() {
        coalesced.request("a");
        coalesced.request("b");
        coalesced.request("a");
        assertThat(executor.tasks).hasSize(2);
        executor.runAll();
        assertThat(reads).containsExactlyInAnyOrder("a", "a", "b");
    }

    @Test
    void afterAReadEndsTheNextRequestStartsANewOne() {
        coalesced.request("a");
        executor.runAll();
        coalesced.request("a");
        assertThat(executor.tasks).hasSize(1);
        executor.runAll();
        assertThat(reads).containsExactly("a", "a");
    }

    @Test
    void aReadThatThrowsIsLoggedByClassAndThePendingOneStillRuns() {
        behaviour = key -> {
            reads.add(key);
            if (reads.size() == 1) {
                coalesced.request("a");
                throw new IllegalStateException("secret detail");
            }
        };
        try (LogCapture log = new LogCapture(CoalescedReads.class)) {
            coalesced.request("a");
            executor.runAll();
            assertThat(log.messages()).containsExactly("A full read failed: IllegalStateException");
            assertThat(log.everything()).noneMatch(line -> line.contains("secret detail"));
        }
        assertThat(reads).containsExactly("a", "a");
        coalesced.request("a");
        executor.runAll();
        assertThat(reads).hasSize(3);
    }
}
