package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.InputStream;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

import org.gregochr.home.music.provider.AppleMusicProvider;
import org.gregochr.home.music.provider.GlobalPlayerProvider;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.state.Event;
import org.gregochr.home.platform.core.state.EventType;
import org.gregochr.home.platform.core.state.GoneState;
import org.gregochr.home.platform.core.state.ResourceState;
import org.gregochr.home.platform.core.state.SnapshotData;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;

import com.networknt.schema.Error;
import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/** Every real reported state of this service, as the codec writes it, satisfies the committed envelope schema. */
class EnvelopeSchemaTest {

    private static final String EPOCH = UUID.randomUUID().toString();
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static Schema schema;
    private final EventCodec codec = EventCodec.withDefaultMapper();

    @BeforeAll
    static void loadSchema() throws IOException {
        try (InputStream in = EnvelopeSchemaTest.class.getResourceAsStream("/schema/event-envelope.schema.json")) {
            schema = SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
                .getSchema(in, InputFormat.JSON);
        }
    }

    private JsonNode written(EventType type, String resource, Object data) {
        Event event = new Event(type, ResourceKey.of("music"), resource, 7, EPOCH,
            Instant.parse("2026-12-27T10:00:00.123Z"), data);
        JsonNode json = MAPPER.readTree(codec.encode(event));
        List<Error> violations = schema.validate(json);
        assertThat(violations).as(json.toString()).isEmpty();
        return json;
    }

    private static ResourceState state(Object reported) {
        return new ResourceState(reported, null, null, null);
    }

    @Test
    void aLiveEntryAGoneOneTheListsStatusAndASnapshotAreValid() {
        RecordingReports reports = new RecordingReports();
        LibraryService service = new LibraryService(
            List.of(new AppleMusicProvider(false), new GlobalPlayerProvider()), reports, new StubNames());
        service.start();
        service.accept(Lists.read(Lists.GOOD));
        Object live = reports.states.get("entries/calm");
        service.accept(Lists.read(Lists.EMPTY_LIST));
        Object gone = reports.states.get("entries/calm");
        service.accept(Lists.read(Lists.ONE_RIGHT_ONE_WRONG));
        Object home = reports.states.get("library/home");

        assertThat(gone).isInstanceOf(GoneState.class);
        assertThat(written(EventType.STATE, "entries/calm", state(live)).at("/data/reported/artist").isNull())
            .isTrue();
        assertThat(written(EventType.STATE, "entries/calm", state(gone)).at("/data/reported/gone").booleanValue())
            .isTrue();
        assertThat(written(EventType.STATE, "library/home", state(home)).at("/data/reported/problems").size())
            .isEqualTo(1);
        Map<String, ResourceState> all = new LinkedHashMap<>();
        all.put("entries/calm", state(live));
        all.put("library/home", state(home));
        written(EventType.SNAPSHOT, null, new SnapshotData(all));
    }
}
