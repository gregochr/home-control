package org.gregochr.home.hue.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.catalogue.Fx;
import org.gregochr.home.hue.catalogue.HueKinds;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.state.SubscriberSink;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.node.ArrayNode;
import tools.jackson.databind.node.ObjectNode;

/** What a subscriber of the real state store sees when the bridge reports the same thing twice. */
class StateEventsTest {

    private static final String MARKER = "end-of-test";

    private final List<Event> events = new CopyOnWriteArrayList<>();
    private final CountDownLatch marked = new CountDownLatch(1);
    private HueRig rig;
    private Subscriber subscriber;

    @BeforeEach
    void start() throws Exception {
        rig = HueRig.planning();
        subscriber = rig.store.subscribe(null, new SubscriberSink() {
            @Override
            public void send(Event event) {
                events.add(event);
                if (event.type() == EventType.OCCURRENCE && MARKER.equals(event.data())) {
                    marked.countDown();
                }
            }

            @Override
            public void sendHeartbeat(Instant at) {
            }

            @Override
            public void close() {
            }
        });
    }

    @AfterEach
    void stop() {
        subscriber.close();
        rig.close();
    }

    /** Turns room 1's grouped light the other way, as the bridge's event would. */
    private static Consumer<ArrayNode> roomFlipped() {
        return data -> {
            ObjectNode on = (ObjectNode) Fx.find(data, 20).path("on");
            on.put("on", !on.path("on").asBoolean());
        };
    }

    @Test
    void theSameBridgeChangeTwiceIsOneStateEventPerAffectedResource() throws Exception {
        rig.service.cacheChanged(Fx.changed(roomFlipped()));
        rig.service.cacheChanged(Fx.changed(roomFlipped()));
        rig.store.publishOccurrence(HueKinds.HOME, MARKER);
        assertThat(marked.await(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS)).isTrue();

        List<String> states = events.stream().filter(event -> event.type() == EventType.STATE)
            .map(Event::resource).toList();
        assertThat(states).containsOnlyOnce(Fx.ROOM_1.path()).doesNotHaveDuplicates();
    }
}
