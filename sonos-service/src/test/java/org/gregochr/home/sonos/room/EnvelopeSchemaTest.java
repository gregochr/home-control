package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.math.BigDecimal;
import java.time.Instant;
import java.util.List;
import java.util.UUID;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.RampState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import tools.jackson.databind.json.JsonMapper;

/** Every real reported state of this service, as the codec writes it, satisfies the committed envelope schema. */
class EnvelopeSchemaTest {

    private static final String EPOCH = UUID.randomUUID().toString();

    private static Schema schema;
    private final EventCodec codec = EventCodec.withDefaultMapper();

    @BeforeAll
    static void loadSchema() throws IOException {
        try (InputStream in = EnvelopeSchemaTest.class.getResourceAsStream("/schema/event-envelope.schema.json")) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(in, InputFormat.JSON);
        }
    }

    private List<Error> violations(String resource, Object reported) {
        return violations(resource, new ResourceState(reported, null, null, null));
    }

    private List<Error> violations(String resource, ResourceState state) {
        Event event = new Event(EventType.STATE, ResourceKey.of("sonos"), resource, 7, EPOCH,
            Instant.parse("2026-12-10T10:00:00.123Z"), state);
        return schema.validate(JsonMapper.builder().build().readTree(codec.encode(event)));
    }

    @Test
    void everyKindOfReportedStateIsValid() {
        FakeSonos sonos = new FakeSonos();
        RecordingReports sink = new RecordingReports();
        RoomStates states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1, 2));
        ResourceKey room = ResourceKey.of("room_1");

        assertThat(violations("rooms/room_1", sink.latest().get(SonosKinds.room(room)))).isEmpty();
        assertThat(violations("rooms/room_2", RoomState.asleep("abc"))).isEmpty();
        assertThat(violations("household/home", sink.latest().get(SonosKinds.HOME))).isEmpty();
        assertThat(violations("household/home", HomeState.initial())).isEmpty();
        assertThat(violations("rooms/room_3", GoneState.of("abc"))).isEmpty();
    }

    @Test
    void aRoomWithARampAndOneWithNoRampAreBothValid() {
        Instant start = Instant.parse("2026-12-14T22:00:00Z");
        RampState ramp = new RampState("c1", "sleep-1", "logarithmic",
            new BigDecimal(40), BigDecimal.ZERO, null, null, 1_500_000L, start, start.plusSeconds(1500), true,
            RampState.Phase.SCHEDULED, 1, new RampState.LastProblem("urn:home-control:problem:device-timeout",
                "ramp/end"));

        assertThat(violations("rooms/room_2", new ResourceState(RoomState.asleep("abc"), null, null, ramp))).isEmpty();
        assertThat(violations("rooms/room_2", new ResourceState(RoomState.asleep("abc"), null, null, null))).isEmpty();
    }
}
