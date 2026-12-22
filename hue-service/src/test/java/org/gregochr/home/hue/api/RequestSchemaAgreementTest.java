package org.gregochr.home.hue.api;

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
import org.gregochr.home.hue.command.Validation;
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
 * a body the schema accepts is one {@link Validation} accepts, and the other way round. A JSON null counts as absent
 * to the service, so the schema has to as well. Three rules are out of the schema's reach and so are not compared: a
 * position past the duration, a brightness with more than two decimals and a whole number written as {@code 30.0}.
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

    private static Case transition(String body, boolean valid) {
        return new Case("TransitionRequest", body, valid, Validation::transition);
    }

    private static Case step(String body, boolean valid) {
        return new Case("BrightnessStepRequest", body, valid, Validation::brightnessStep);
    }

    private static Case light(String body, boolean valid) {
        return new Case("LightRequest", body, valid, Validation::light);
    }

    private static Case recall(String body, boolean valid) {
        return new Case("SceneRecallRequest", body, valid, Validation::recall);
    }

    private static Case restore(String body, boolean valid) {
        return new Case("SnapshotRestoreRequest", body, valid, Validation::restore);
    }

    static Stream<Case> bodies() {
        return Stream.of(
            transition("{}", true), transition("{\"transitionMs\":0}", true),
            transition("{\"transitionMs\":6000000}", true), transition("{\"transitionMs\":6000001}", false),
            transition("{\"transitionMs\":-1}", false), transition("{\"transitionMs\":\"1\"}", false),
            transition("{\"transitionMs\":null}", true), transition("{\"other\":1}", true),
            transition("[]", false), transition("\"x\"", false),

            step("{}", true), step("{\"step\":1}", true), step("{\"step\":100}", true),
            step("{\"step\":0}", false), step("{\"step\":101}", false), step("{\"step\":2.5}", false),
            step("{\"step\":\"5\"}", false), step("{\"step\":null}", true), step("{\"other\":1}", true),
            step("{\"transitionMs\":0}", true), step("{\"transitionMs\":800}", true),
            step("{\"transitionMs\":801}", false), step("{\"transitionMs\":-1}", false),
            step("{\"transitionMs\":null}", true), step("[]", false),

            light("{\"on\":true}", true), light("{\"on\":false}", true), light("{\"on\":null}", false),
            light("{}", false), light("{\"transitionMs\":10}", false), light("[]", false),
            light("{\"on\":false,\"brightness\":40}", false), light("{\"on\":false,\"mirek\":200}", false),
            light("{\"on\":false,\"brightness\":null}", true),
            light("{\"on\":false,\"brightness\":null,\"mirek\":null}", true),
            light("{\"on\":null,\"brightness\":50}", true), light("{\"on\":null,\"mirek\":null}", false),
            light("{\"on\":true,\"brightness\":40}", true), light("{\"on\":\"yes\"}", false),
            light("{\"brightness\":0}", false), light("{\"brightness\":0.5}", true),
            light("{\"brightness\":100}", true), light("{\"brightness\":100.5}", false),
            light("{\"brightness\":\"x\"}", false), light("{\"mirek\":153}", true), light("{\"mirek\":152}", false),
            light("{\"mirek\":500}", true), light("{\"mirek\":501}", false),
            light("{\"on\":true,\"transitionMs\":-1}", false), light("{\"on\":true,\"transitionMs\":null}", true),

            recall("{}", true), recall("{\"brightness\":50}", true), recall("{\"brightness\":0}", false),
            recall("{\"brightness\":null}", true), recall("{\"mode\":\"static\"}", true),
            recall("{\"mode\":\"dynamic\"}", true), recall("{\"mode\":\"active\"}", true),
            recall("{\"mode\":\"x\"}", false), recall("{\"mode\":null}", true), recall("{\"mode\":5}", false),
            recall("{\"transitionMs\":null}", true), recall("{\"transitionMs\":-1}", false), recall("[]", false),

            restore("{\"transitionMs\":1000}", true), restore("{\"transitionMs\":0}", true),
            restore("{\"transitionMs\":99999999}", true), restore("{\"transitionMs\":null}", false),
            restore("{\"transitionMs\":-1}", false), restore("{}", false), restore("[]", false),
            restore("{\"transitionMs\":1000,\"positionMs\":5}", false),
            restore("{\"transitionMs\":1000,\"durationMs\":3}", false),
            restore("{\"transitionMs\":1000,\"positionMs\":null,\"durationMs\":null}", true),
            restore("{\"transitionMs\":null,\"positionMs\":1,\"durationMs\":2}", true),
            restore("{\"positionMs\":5,\"durationMs\":10}", true), restore("{\"positionMs\":5,\"durationMs\":5}", true),
            restore("{\"positionMs\":5}", false), restore("{\"durationMs\":5}", false),
            restore("{\"positionMs\":5,\"durationMs\":null}", false),
            restore("{\"positionMs\":-1,\"durationMs\":5}", false));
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
        assertThat(covered).containsExactlyInAnyOrder("TransitionRequest", "LightRequest", "SceneRecallRequest",
            "SnapshotRestoreRequest", "BrightnessStepRequest");
    }
}
