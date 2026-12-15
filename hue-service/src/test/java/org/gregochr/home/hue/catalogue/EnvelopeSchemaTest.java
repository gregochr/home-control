package org.gregochr.home.hue.catalogue;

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
        Event event = new Event(EventType.STATE, ResourceKey.of("hue"), resource, 7, EPOCH,
            Instant.parse("2026-12-10T10:00:00.123Z"), state);
        return schema.validate(JsonMapper.builder().build().readTree(codec.encode(event)));
    }

    @Test
    void everyKindOfReportedStateIsValid() {
        RecordingReports sink = new RecordingReports();
        CatalogueService service = new CatalogueService(Pins.NONE, sink);
        service.start();
        service.online(true);
        service.cacheChanged(Fx.view());
        service.cacheChanged(Fx.changed(Fx.remove(11)));

        assertThat(violations("rooms/room_1", sink.lastReport(Fx.ROOM_1))).isEmpty();
        assertThat(sink.lastReport(Fx.ROOM_1)).isInstanceOf(GroupState.class);
        assertThat(violations("bridge/home", sink.lastReport(HueKinds.HOME))).isEmpty();
        assertThat(sink.lastReport(HueKinds.HOME)).isInstanceOf(HomeState.class);
        assertThat(sink.lastReport(Fx.ZONE_A)).isInstanceOf(GoneState.class);
        assertThat(violations("zones/zone_a", sink.lastReport(Fx.ZONE_A))).isEmpty();
        assertThat(violations("bridge/home", HomeState.initial())).isEmpty();
    }

    @Test
    void aGroupWithARampAndOneWithNoRampAreBothValid() {
        RecordingReports sink = new RecordingReports();
        CatalogueService service = new CatalogueService(Pins.NONE, sink);
        service.start();
        service.online(true);
        service.cacheChanged(Fx.view());
        Object reported = sink.lastReport(Fx.ROOM_1);
        Instant start = Instant.parse("2026-12-14T22:00:00Z");
        RampState ramp = new RampState("00000000-0000-4000-8000-000000000001", "dusk-1", "cubic",
            new BigDecimal("60.00"), new BigDecimal("0.00"), 222, 500, 2_100_000L, start, start.plusSeconds(2100), true,
            RampState.Phase.RUNNING, 0, null);

        assertThat(violations("rooms/room_1", new ResourceState(reported, null, null, ramp))).isEmpty();
        assertThat(violations("rooms/room_1", new ResourceState(reported, null, null, null))).isEmpty();
    }
}
