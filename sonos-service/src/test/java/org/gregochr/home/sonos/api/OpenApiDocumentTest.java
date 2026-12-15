package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gregochr.home.sonos.config.ApiStubs;
import org.gregochr.home.sonos.config.SonosServiceApplication;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springdoc.core.customizers.OpenApiCustomizer;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.SerializationFeature;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/**
 * Generates the service's OpenAPI document and compares it with the committed {@code openapi.json}, field by field in
 * sorted order. The running service serves no document (springdoc is a test dependency, and its endpoint is off
 * outside this test); the file is what other clients and the {@code openapi-diff} CI step read.
 *
 * <p>When the API changes on purpose, regenerate the file (see {@link #REGENERATE}) and commit it.
 */
@Tag("spring")
@SpringBootTest(classes = SonosServiceApplication.class, properties = "springdoc.api-docs.enabled=true")
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import({ApiStubs.class, OpenApiDocumentTest.ArtDescriptions.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class OpenApiDocumentTest {

    static final String REGENERATE = "./mvnw -pl sonos-service -am test -Dtest=OpenApiDocumentTest "
        + "-Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true";

    private static final Path COMMITTED = Path.of("openapi.json");
    private static final JsonMapper SORTED = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).enable(SerializationFeature.INDENT_OUTPUT).build();

    /**
     * Describes the two art endpoints, whose bodies are images and not JSON: springdoc cannot read that from the
     * controller (it is a test dependency, and the running service carries no OpenAPI annotations), so the test's
     * document states it. The 200 is a binary JPEG or PNG; the others are the statuses a caller must handle.
     */
    @TestConfiguration(proxyBeanMethods = false)
    static class ArtDescriptions {

        @Bean
        OpenApiCustomizer artOperations() {
            return openApi -> {
                for (String path : new String[] {"/v1/rooms/{room}/art", "/v1/favourites/{alias}/art"}) {
                    Operation get = openApi.getPaths().get(path).getGet();
                    Schema<?> binary = new StringSchema().format("binary");
                    Content image = new Content().addMediaType("image/jpeg", new MediaType().schema(binary))
                        .addMediaType("image/png", new MediaType().schema(binary));
                    ApiResponses responses = get.getResponses() == null ? new ApiResponses() : get.getResponses();
                    responses.addApiResponse("200", new ApiResponse().description("The image").content(image));
                    responses.addApiResponse("304", new ApiResponse().description("The If-None-Match tag matches"));
                    Content problems = new Content().addMediaType("application/problem+json",
                        new MediaType().schema(new Schema<>().$ref("#/components/schemas/Problem")));
                    for (String[] problem : new String[][] {{"404", "Unknown resource, or the art is gone or none"},
                        {"406", "Accept admits neither image type"}, {"502", "The art source answered badly"},
                        {"503", "The speaker is offline, or art fetching is busy"},
                        {"504", "The art source timed out"}}) {
                        responses.addApiResponse(problem[0], new ApiResponse().description(problem[1])
                            .content(problems));
                    }
                    get.setResponses(responses);
                }
            };
        }
    }

    @Autowired
    private MockMvc mvc;

    /** The document as springdoc builds it, without the server list (which is the test's host), sorted. */
    private String generated() throws Exception {
        String body = mvc.perform(get("/v3/api-docs")).andExpect(status().isOk()).andReturn().getResponse()
            .getContentAsString(StandardCharsets.UTF_8);
        JsonNode tree = SORTED.readTree(body);
        ((ObjectNode) tree).remove("servers");
        return SORTED.writeValueAsString(SORTED.treeToValue(tree, Object.class)) + "\n";
    }

    @Test
    void theCommittedDocumentIsWhatTheCodeGenerates() throws Exception {
        String generated = generated();
        if (Boolean.getBoolean("home.openapi.write")) {
            Files.writeString(COMMITTED, generated, StandardCharsets.UTF_8);
        }
        assertThat(read()).as("sonos-service/openapi.json is out of date. Regenerate it with:%n%s%nand commit it.",
            REGENERATE).isEqualTo(generated);
    }

    private static String read() throws IOException {
        return Files.exists(COMMITTED) ? Files.readString(COMMITTED, StandardCharsets.UTF_8) : "";
    }

    @Test
    void theDocumentDescribesEveryEndpointOfTheService() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        for (String path : new String[] {"/v1/rooms/{room}", "/v1/rooms/{room}/play", "/v1/rooms/{room}/pause",
            "/v1/rooms/{room}/playpause", "/v1/rooms/{room}/next", "/v1/rooms/{room}/previous",
            "/v1/rooms/{room}/volume", "/v1/rooms/{room}/volume/up", "/v1/rooms/{room}/volume/down",
            "/v1/rooms/{room}/group-volume", "/v1/rooms/{room}/mute", "/v1/rooms/{room}/unmute",
            "/v1/rooms/{room}/mute/toggle", "/v1/catalogue", "/v1/state", "/v1/events", "/v1/commands",
            "/v1/commands/{id}"}) {
            assertThat(paths.has(path)).as(path).isTrue();
        }
        assertThat(paths.has("/actuator/health")).as("only /v1 is documented").isFalse();
    }

    @Test
    void bothVolumePutsTakeTheVolumeRequestWithARequiredBoundedVolume() throws Exception {
        JsonNode document = SORTED.readTree(generated());
        for (String path : new String[] {"/v1/rooms/{room}/volume", "/v1/rooms/{room}/group-volume"}) {
            JsonNode request = document.path("paths").path(path).path("put").path("requestBody");
            assertThat(request.path("required").asBoolean()).as(path).isTrue();
            assertThat(request.path("content").path("application/json").path("schema").path("$ref").asString())
                .as(path).isEqualTo("#/components/schemas/VolumeRequest");
        }
        JsonNode schema = document.path("components").path("schemas").path("VolumeRequest");
        assertThat(schema.path("required").get(0).asString()).isEqualTo("volume");
        assertThat(schema.path("required")).hasSize(1);
        assertThat(schema.path("type").asString()).isEqualTo("object");
        assertThat(schema.path("properties").path("volume").path("type").asString()).isEqualTo("integer");
        assertThat(schema.path("properties").path("volume").path("minimum").asInt()).isZero();
        assertThat(schema.path("properties").path("volume").path("maximum").asInt()).isEqualTo(100);
        assertThat(schema.path("examples").get(0).path("volume").asInt()).isEqualTo(30);
        assertThat(schema.path("properties").has("value")).isFalse();
    }

    @Test
    void theArtEndpointsDescribeAnImageBodyAndEveryStatusACallerMustHandle() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        for (String path : new String[] {"/v1/rooms/{room}/art", "/v1/favourites/{alias}/art"}) {
            JsonNode responses = paths.path(path).path("get").path("responses");
            for (String status : new String[] {"200", "304", "404", "406", "502", "503", "504"}) {
                assertThat(responses.has(status)).as(path + " " + status).isTrue();
            }
            JsonNode content = responses.path("200").path("content");
            assertThat(content.has("image/jpeg")).isTrue();
            assertThat(content.has("image/png")).isTrue();
            assertThat(content.path("image/png").path("schema").path("format").asString()).isEqualTo("binary");
            assertThat(content.has("*/*")).isFalse();
        }
    }

    @Test
    void everyOperationHasAProblemResponseAndEveryCommandA202() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        paths.properties().forEach(path -> path.getValue().properties().forEach(method -> {
            assertThat(method.getValue().path("responses").has("default")).as(path.getKey()).isTrue();
            if (method.getKey().equals("post") || method.getKey().equals("put")) {
                assertThat(method.getValue().path("responses").has("202")).as(path.getKey()).isTrue();
            }
        }));
    }
}
