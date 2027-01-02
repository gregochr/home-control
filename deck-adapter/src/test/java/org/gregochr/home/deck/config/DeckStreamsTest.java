package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.events.HueGroupView;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MirrorKit;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.platform.client.follow.StreamEnvironment;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.gregochr.home.platform.client.testing.LogCapture;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.FixedRandom;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.ParkingWaiter;
import org.junit.jupiter.api.Test;

/** What the streams' shared announcement does when a listener misbehaves. */
class DeckStreamsTest {

    private final ManualScheduler scheduler = new ManualScheduler();

    private DeckStreams streams() {
        DeckLayout layout = DeckLayout.parse(new DeckLayout.Raw("http://127.0.0.1:8000", "http://127.0.0.1:1",
            "http://127.0.0.1:2", "deck", Duration.ofSeconds(60), Duration.ofSeconds(15), List.of(), List.of(),
            List.of(), List.of(), "", List.of()));
        StreamEnvironment environment = new StreamEnvironment(scheduler.clock().ticker(),
            scheduler, new ParkingWaiter(scheduler.clock()),
            new FixedRandom(0.5), new LivenessRegistry());
        return new DeckStreams(layout, StreamSettings.defaults(), environment);
    }

    @Test
    void eachMirrorKeepsAThousandResourcesAndRefusesTheNext() {
        Mirror mirror = streams().mirror(ServiceName.HUE);
        Map<String, View> views = new LinkedHashMap<>();
        for (int index = 0; index < 1_001; index++) {
            views.put("rooms/r" + index, HueGroupView.UNKNOWN);
        }

        MirrorKit.snapshot(mirror, "run1", views);

        assertThat(mirror.views()).hasSize(1_000).containsKey("rooms/r999").doesNotContainKey("rooms/r1000");
    }

    @Test
    void aListenerThatThrowsDoesNotStopTheOnesAfterItNorLeakAnything() {
        DeckStreams streams = streams();
        List<String> heard = new ArrayList<>();
        streams.addListener(service -> heard.add("first " + service));
        streams.addListener(service -> {
            throw new IllegalStateException("the title was Song by Band");
        });
        streams.addListener(service -> heard.add("third " + service));

        try (LogCapture log = new LogCapture()) {
            streams.announce(ServiceName.HUE);

            assertThat(heard).containsExactly("first HUE", "third HUE");
            assertThat(log.messages()).anyMatch(message -> message.contains("threw IllegalStateException"));
            assertThat(log.messages()).noneMatch(message -> message.contains("Song by Band"));
        }
    }
}
