package org.gregochr.home.hue.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;

import org.gregochr.home.hue.bridge.BridgeMonitor;
import org.gregochr.home.hue.config.HueServiceApplication;
import org.gregochr.home.hue.config.StubBeans;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.context.bean.override.mockito.MockitoBean;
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
@SpringBootTest(classes = HueServiceApplication.class, properties = {"hue.bridge-ip=127.0.0.1",
    "hue.bridge-id=0000000000000000", "springdoc.api-docs.enabled=true"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(StubBeans.class)
class OpenApiDocumentTest {

    static final String REGENERATE = "./mvnw -pl hue-service -am test -Dtest=OpenApiDocumentTest "
        + "-Dsurefire.failIfNoSpecifiedTests=false -Dhome.openapi.write=true";

    private static final Path KEY = StubBeans.keyFile();
    private static final Path COMMITTED = Path.of("openapi.json");
    private static final JsonMapper SORTED = JsonMapper.builder()
        .enable(SerializationFeature.ORDER_MAP_ENTRIES_BY_KEYS).enable(SerializationFeature.INDENT_OUTPUT).build();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("hue.app-key-file", KEY::toString);
    }

    @MockitoBean
    private BridgeMonitor monitor;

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
        assertThat(read()).as("hue-service/openapi.json is out of date. Regenerate it with:%n%s%nand commit it.",
            REGENERATE).isEqualTo(generated);
    }

    private static String read() throws IOException {
        return Files.exists(COMMITTED) ? Files.readString(COMMITTED, StandardCharsets.UTF_8) : "";
    }

    @Test
    void theDocumentDescribesEveryEndpointOfTheService() throws Exception {
        JsonNode paths = SORTED.readTree(generated()).path("paths");
        for (String path : new String[] {"/v1/{kind}/{key}/on", "/v1/{kind}/{key}/off", "/v1/{kind}/{key}/toggle",
            "/v1/{kind}/{key}/light", "/v1/{kind}/{key}/snapshot", "/v1/{kind}/{key}/snapshot/restore",
            "/v1/{kind}/{key}/ramp", "/v1/{kind}/{key}/brightness/up", "/v1/{kind}/{key}/brightness/down",
            "/v1/scenes/{scene}/recall", "/v1/bridge/home/all-off", "/v1/catalogue",
            "/v1/state", "/v1/events", "/v1/commands", "/v1/commands/{id}"}) {
            assertThat(paths.has(path)).as(path).isTrue();
        }
        assertThat(paths.has("/actuator/health")).as("only /v1 is documented").isFalse();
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
