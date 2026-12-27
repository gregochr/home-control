package org.gregochr.home.music.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;

/**
 * Generates the service's OpenAPI document and compares it with the committed {@code openapi.json}, field by field in
 * sorted order. The running service serves no document (springdoc is a test dependency, and its endpoint is off
 * outside this test); the file is what other clients and the {@code openapi-diff} CI step read.
 *
 * <p>When the API changes on purpose, regenerate the file (see {@link #REGENERATE}) and commit it.
 */
@Tag("spring")
@SpringBootTest(classes = MusicServiceApplication.class, properties = {"music.file=/nonexistent/music.yaml",
    "springdoc.api-docs.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
class OpenApiDocumentTest {

    static final String REGENERATE = "./mvnw -pl music-service -am test -Dtest=OpenApiDocumentTest "
        + "-Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true";

    private static final Path COMMITTED = Path.of("openapi.json");
    private static final JsonMapper SORTED = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).enable(SerializationFeature.INDENT_OUTPUT).build();

    @Autowired
    private MockMvc mvc;

    /** The document as springdoc builds it, without the server list (which is the test's host), sorted. */
    private String generated() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
        JsonNode tree = SORTED.readTree(body);
        ((tools.jackson.databind.node.ObjectNode) tree).remove("servers");
        return SORTED.writeValueAsString(SORTED.treeToValue(tree, Object.class)) + "\n";
    }

    @Test
    void theCommittedDocumentIsWhatTheCodeGenerates() throws Exception {
        String generated = generated();
        if (Boolean.getBoolean("home.openapi.write")) {
            Files.writeString(COMMITTED, generated, StandardCharsets.UTF_8);
        }
        assertThat(read()).as("music-service/openapi.json is out of date. Regenerate it with:%n%s%nand commit it.",
            REGENERATE).isEqualTo(generated);
    }

    private static String read() throws IOException {
        return Files.exists(COMMITTED) ? Files.readString(COMMITTED, StandardCharsets.UTF_8) : "";
    }

    @Test
    void aGoneEntryIsAllowedByTheStateSchemas() throws Exception {
        JsonNode entry = SORTED.readTree(generated()).path("components").path("schemas").path("EntryState");

        assertThat(entry.path("required").valueStream().map(JsonNode::stringValue)).containsExactlyInAnyOrder("id",
            "online");
        assertThat(entry.path("properties").has("gone")).isTrue();
    }

    @Test
    void theDocumentDescribesEveryEndpointOfTheService() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        for (String path : new String[] {"/v1/catalogue", "/v1/entries/{key}", "/v1/state", "/v1/events",
            "/v1/commands", "/v1/commands/{id}"}) {
            assertThat(paths.has(path)).as(path).isTrue();
        }
        assertThat(paths.has("/v1/search")).as("no search yet").isFalse();
        assertThat(paths.has("/actuator/health")).as("only /v1 is documented").isFalse();
    }

    @Test
    void everyOperationHasAProblemResponseAndNoneIsACommand() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        paths.properties().forEach(path -> path.getValue().properties().forEach(method -> {
            assertThat(method.getValue().path("responses").has("default")).as(path.getKey()).isTrue();
            assertThat(method.getKey()).as(path.getKey()).isIn("get", "head");
        }));
    }
}
