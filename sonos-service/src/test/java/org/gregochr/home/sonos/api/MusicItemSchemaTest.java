package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.stream.Stream;

import com.networknt.schema.InputFormat;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The committed schema names every music service and kind of item a speaker is asked to play, so that a generated
 * client can send each and read each in a room's state. A new one without its schema fails here.
 */
class MusicItemSchemaTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode document;

    @BeforeAll
    static void readDocument() throws IOException {
        document = MAPPER.readTree(Files.readString(Path.of("openapi.json")));
    }

    private static JsonNode schema(String name) {
        return document.path("components").path("schemas").path(name);
    }

    private static List<String> values(JsonNode schema) {
        List<String> values = new ArrayList<>();
        schema.path("enum").forEach(value -> {
            if (!value.isNull()) {
                values.add(value.asString());
            }
        });
        return values;
    }

    @Test
    void everyItemSchemaNamesWhatASpeakerCanBeAskedToPlay() {
        List<MusicItem.Provider> played = Stream.of(MusicItem.Provider.values()).filter(SpeakerItem::plays).toList();
        String[] providers = played.stream().map(MusicItem.Provider::label).toArray(String[]::new);
        String[] types = Stream.of(MusicItem.Type.values())
            .filter(type -> played.stream().anyMatch(provider -> provider.has(type))).map(MusicItem.Type::label)
            .toArray(String[]::new);

        JsonNode item = schema("MusicItem").path("properties");
        assertThat(values(item.path("provider"))).containsExactlyInAnyOrder(providers);
        assertThat(values(item.path("type"))).containsExactlyInAnyOrder(types);
        // The one description of an item is the one the request and the room's state use.
        for (String user : List.of("ItemRequest", "RoomReported")) {
            assertThat(schema(user).path("properties").path("item").toString())
                .contains("#/components/schemas/MusicItem");
        }
    }

    private static int errors(String schema, String body) {
        ObjectNode root = MAPPER.createObjectNode();
        root.put("$ref", "#/components/schemas/" + schema);
        root.set("components", document.path("components"));
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
            .getSchema(MAPPER.writeValueAsString(root), InputFormat.JSON).validate(MAPPER.readTree(body)).size();
    }

    @ParameterizedTest
    @CsvSource(delimiter = '|', textBlock = """
        global-player | station  | global_svc_901
        apple-music   | playlist | pl.00000000000000000000000000000000
        apple-music   | album    | 1
        """)
    void aRequestAndAStateWithTheItemValidate(String provider, String type, String id) {
        String item = "{\"provider\":\"" + provider + "\",\"type\":\"" + type + "\",\"id\":\"" + id + "\"}";

        assertThat(errors("ItemRequest", "{\"item\":" + item + "}")).isZero();
        assertThat(errors("MusicItem", item)).isZero();
    }
}
