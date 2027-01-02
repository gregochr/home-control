package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.client.follow.LinkState;
import org.junit.jupiter.api.Test;

/** What the informational devices component says: words and counts, in a stable order. */
class DeviceReportTest {

    @Test
    void aStreamIsDescribedByItsLinkAgeAndCounters() {
        assertThat(DeviceReport.describe(LinkState.OK, Duration.ofMillis(12_900), 2, 3, 6, 4, 5))
            .containsEntry("link", "ok").containsEntry("lastActivityAgeSeconds", 12L)
            .containsEntry("epochChanges", 2).containsEntry("protocolErrors", 3).containsEntry("skippedEvents", 6)
            .containsEntry("pendingKeys", 4)
            .containsEntry("unresolved", 5);
        assertThat(DeviceReport.describe(LinkState.OFFLINE, null, 0, 0, 0, 0, 0).keySet()).containsExactly("link",
            "lastActivityAgeSeconds", "epochChanges", "protocolErrors", "skippedEvents",
            "pendingKeys", "unresolved");
        assertThat(DeviceReport.describe(LinkState.OFFLINE, null, 0, 0, 0, 0, 0)).containsEntry(
            "lastActivityAgeSeconds", null);
        assertThat(List.of(DeviceReport.describe(LinkState.STALE, Duration.ZERO, 0, 0, 0, 0, 0).get("link")))
            .containsExactly("stale");
    }
}
