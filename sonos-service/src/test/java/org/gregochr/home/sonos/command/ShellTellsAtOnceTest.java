package org.gregochr.home.sonos.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

/**
 * Section 15: what the shell sent and what came of it are told to the memory before the room is asked again, however
 * late everything else is taken in.
 */
class ShellTellsAtOnceTest {

    private final Book book = new Book();
    private final List<RoomEvent> arrived = new ArrayList<>();
    private int drawn;

    ShellTellsAtOnceTest() {
        book.tellLate(event -> 0, event -> {
            drawn++;
            return 5;
        }, told -> arrived.add(told.what()));
    }

    @Test
    void theShellsOwnSendAndItsAnswerAreInTheMemoryAtOnce() {
        long load = book.tellOwn("Kitchen", new RoomEvent.OtherPlayed(), 10);
        book.tellOwn("Kitchen", load, new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false), 10);

        assertThat(arrived).containsExactly(new RoomEvent.OtherPlayed(),
            new RoomEvent.Answered(load, Restore.Delivery.ANSWERED, false));
        assertThat(drawn).as("each one's delay is still drawn, so that no other shifts").isEqualTo(2);
    }

    @Test
    void anythingElseStillTakesItsTime() {
        book.tell("Kitchen", new RoomEvent.OtherPlayed(), 10);
        book.deliver(14);
        assertThat(arrived).isEmpty();

        book.deliver(15);

        assertThat(arrived).containsExactly(new RoomEvent.OtherPlayed());
    }
}
