package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.List;
import java.util.Queue;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

class ReadAgainTest {

    private static final LinkKey AV = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private static final LinkKey RC = new LinkKey(FakeIds.player(1), EventService.RENDERING_CONTROL);

    private final List<LinkKey> asked = new ArrayList<>();
    private final List<Duration> waits = new ArrayList<>();
    private final Queue<Runnable> due = new ArrayDeque<>();
    private final ReadAgain again = new ReadAgain(asked::add, (task, wait) -> {
        due.add(task);
        waits.add(wait);
    }, Duration.ofSeconds(1), Duration.ofSeconds(5));

    @Test
    void eachFailureWaitsTwiceAsLongUpToTheLongestAndAnAnswerStartsOver() {
        for (int round = 0; round < 5; round++) {
            again.failed(AV);
            due.remove().run();
        }
        again.answered(AV);
        again.failed(AV);

        assertThat(waits).extracting(Duration::toSeconds).containsExactly(1L, 2L, 4L, 5L, 5L, 1L);
        assertThat(asked).hasSize(5);
    }

    @Test
    void oneAskWaitsForEachSource() {
        again.failed(AV);
        again.failed(AV);
        again.overtaken(AV);
        again.failed(RC);

        assertThat(due).hasSize(2);
        due.remove().run();
        again.overtaken(AV);
        assertThat(due).hasSize(2);
        assertThat(waits).extracting(Duration::toSeconds).containsExactly(1L, 1L, 1L);
    }
}
