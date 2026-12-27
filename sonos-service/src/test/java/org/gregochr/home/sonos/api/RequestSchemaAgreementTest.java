package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.function.Consumer;
import java.util.stream.Stream;

import com.networknt.schema.InputFormat;
import com.networknt.schema.Schema;
import com.networknt.schema.SchemaRegistry;
import com.networknt.schema.SpecificationVersion;
import org.gregochr.home.sonos.command.StreamUrls;
import org.gregochr.home.sonos.command.Validation;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.junit.jupiter.api.BeforeAll;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.MethodSource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * The committed schema of each request body and the service's own validation answer the same for every body below:
 * a body the schema accepts is one the service accepts, and the other way round. A JSON null counts as absent to the
 * service, so the schema has to as well. Rules out of the schema's reach are not compared: a URL's
 * scheme and host, a blank title and a whole number written as {@code 30.0}.
 */
class RequestSchemaAgreementTest {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private static JsonNode document;

    @BeforeAll
    static void readDocument() throws IOException {
        document = MAPPER.readTree(Files.readString(Path.of("openapi.json")));
    }

    private record Case(String schema, String body, boolean valid, Consumer<JsonNode> validation) {

        @Override
        public String toString() {
            return schema + " " + body + (valid ? " is valid" : " is refused");
        }
    }

    private static Case volume(String body, boolean valid) {
        return new Case("VolumeRequest", body, valid, Validation::volume);
    }

    private static Case group(String body, boolean valid) {
        return new Case("GroupRequest", body, valid, Validation::to);
    }

    private static Case favourite(String body, boolean valid) {
        return new Case("FavouriteRequest", body, valid, json -> {
            Validation.members(json);
            Validation.optionalVolume(json);
        });
    }

    private static Case stream(String body, boolean valid) {
        return new Case("StreamRequest", body, valid, json -> {
            StreamUrls.target(Validation.text(json, "url"), Validation.text(json, "title"));
            Validation.members(json);
            Validation.optionalVolume(json);
        });
    }

    private static final String ITEM = "\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":\"1\"}";

    private static Case item(String body, boolean valid) {
        return new Case("ItemRequest", body, valid, json -> {
            Validation.item(json);
            Validation.members(json);
            Validation.optionalVolume(json);
        });
    }

    static Stream<Case> bodies() {
        String longUrl = "http://h.example.com/" + "a".repeat(2_049 - "http://h.example.com/".length());
        String longestUrl = "http://h.example.com/" + "a".repeat(2_048 - "http://h.example.com/".length());
        return Stream.of(
            volume("{\"volume\":30}", true), volume("{\"volume\":0}", true), volume("{\"volume\":100}", true),
            volume("{\"volume\":101}", false), volume("{\"volume\":-1}", false), volume("{}", false),
            volume("{\"volume\":null}", false), volume("{\"volume\":\"30\"}", false), volume("[]", false),
            volume("{\"volume\":30,\"other\":1}", true),

            group("{}", true), group("{\"to\":\"lounge\"}", true), group("{\"to\":null}", true),
            group("{\"to\":5}", false), group("[]", false),

            favourite("{}", true), favourite("{\"members\":[]}", true), favourite("{\"members\":null}", true),
            favourite("{\"members\":[\"a\",\"b\"]}", true), favourite("{\"members\":[1]}", false),
            favourite("{\"members\":\"a\"}", false), favourite("{\"volume\":null}", true),
            favourite("{\"volume\":40}", true), favourite("{\"volume\":101}", false),
            favourite("{\"volume\":\"x\"}", false), favourite("{\"members\":null,\"volume\":null}", true),
            favourite("{\"members\":[" + "\"a\",".repeat(32) + "\"a\"]}", false),
            favourite("[]", false),

            stream("{\"url\":\"http://h.example.com/s\",\"title\":\"Radio\"}", true),
            stream("{\"url\":\"https://h.example.com/s\",\"title\":\"Radio\",\"volume\":20}", true),
            stream("{\"url\":\"http://h.example.com/s\",\"title\":\"Radio\",\"members\":null,\"volume\":null}", true),
            stream("{\"url\":\"" + longestUrl + "\",\"title\":\"Radio\"}", true),
            stream("{\"url\":\"" + longUrl + "\",\"title\":\"Radio\"}", false),
            stream("{\"title\":\"Radio\"}", false), stream("{\"url\":\"http://h.example.com/s\"}", false),
            stream("{\"url\":null,\"title\":\"Radio\"}", false),
            stream("{\"url\":\"http://h.example.com/s\",\"title\":null}", false),
            stream("{\"url\":\"http://h.example.com/s\",\"title\":\"\"}", false),
            stream("{\"url\":5,\"title\":\"Radio\"}", false),
            stream("{\"url\":\"http://h.example.com/s\",\"title\":\"Radio\",\"volume\":101}", false),
            stream("[]", false),

            item("{" + ITEM + "}", true), item("{\"link\":\"https:" + "//music.apple.com/gb/album/a/1\"}", true),
            item("{" + ITEM + ",\"link\":null,\"title\":null,\"members\":[],\"volume\":20}", true),
            item("{\"item\":null,\"link\":\"https:" + "//music.apple.com/gb/song/a/1\"}", true),
            item("{\"item\":{\"provider\":\"spotify\",\"type\":\"album\",\"id\":\"1\"}}", false),
            item("{\"item\":{\"provider\":\"apple-music\",\"type\":\"mix\",\"id\":\"1\"}}", false),
            item("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\"}}", false),
            item("{\"item\":{\"provider\":\"apple-music\",\"type\":\"album\",\"id\":1}}", false),
            item("{\"item\":\"x\"}", false), item("{\"link\":5}", false),
            item("{" + ITEM + ",\"title\":\"\"}", false), item("{" + ITEM + ",\"title\":5}", false),
            item("{" + ITEM + ",\"volume\":101}", false), item("[]", false),
            item("{" + ITEM + ",\"shuffle\":true}", true), item("{" + ITEM + ",\"shuffle\":false}", true),
            item("{" + ITEM + ",\"shuffle\":null}", true), item("{" + ITEM + ",\"shuffle\":\"true\"}", false),
            item("{" + ITEM + ",\"shuffle\":1}", false));
    }

    private Schema schemaOf(String name) {
        ObjectNode root = ((ObjectNode) document).deepCopy();
        root.put("$ref", "#/components/schemas/" + name);
        return SchemaRegistry.withDefaultDialect(SpecificationVersion.DRAFT_2020_12)
            .getSchema(root.toString(), InputFormat.JSON);
    }

    private static boolean serviceAccepts(Case sample, JsonNode body) {
        try {
            sample.validation().accept(body);
            return true;
        } catch (CommandRejectedException e) {
            return false;
        }
    }

    @ParameterizedTest
    @MethodSource("bodies")
    void theSchemaAndTheServiceAgreeOnWhatIsValid(Case sample) {
        JsonNode body = MAPPER.readTree(sample.body());

        boolean schemaAccepts = schemaOf(sample.schema()).validate(body).isEmpty();
        boolean accepted = serviceAccepts(sample, body);

        assertThat(accepted).as("the service on %s", sample).isEqualTo(sample.valid());
        assertThat(schemaAccepts).as("the schema on %s", sample).isEqualTo(sample.valid());
    }

    @Test
    void everyBodyOfEachSchemaIsCovered() {
        List<String> covered = bodies().map(Case::schema).distinct().toList();
        assertThat(covered).containsExactlyInAnyOrder("VolumeRequest", "GroupRequest", "FavouriteRequest",
            "StreamRequest", "ItemRequest");
    }
}
