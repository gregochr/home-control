package org.gregochr.home.platform.web.sse;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;

/** The per-address stream counter. */
@Tag("spring")
class SubscriberSlotsTest {

    private final SubscriberSlots slots = new SubscriberSlots();

    @Test
    void anAddressMayHoldEightStreamsAndNoMore() {
        for (int i = 0; i < SubscriberSlots.PER_ADDRESS; i++) {
            slots.acquire("10.0.0.1");
        }
        assertThat(slots.held("10.0.0.1")).isEqualTo(8);
        assertThatThrownBy(() -> slots.acquire("10.0.0.1")).isInstanceOfSatisfying(CommandRejectedException.class,
            rejected -> assertThat(rejected.problem().type()).isEqualTo(ProblemType.SUBSCRIBER_LIMIT));
        slots.acquire("10.0.0.2");
        assertThat(slots.held("10.0.0.2")).isEqualTo(1);
    }

    @Test
    void releasingGivesASlotBackAndTheLastReleaseForgetsTheAddress() {
        slots.acquire("10.0.0.1");
        slots.acquire("10.0.0.1");
        slots.release("10.0.0.1");
        assertThat(slots.held("10.0.0.1")).isEqualTo(1);
        slots.release("10.0.0.1");
        assertThat(slots.held("10.0.0.1")).isZero();
    }

    @Test
    void releasingAnAddressThatHoldsNothingChangesNothing() {
        slots.release("10.0.0.9");
        assertThat(slots.held("10.0.0.9")).isZero();
    }
}
