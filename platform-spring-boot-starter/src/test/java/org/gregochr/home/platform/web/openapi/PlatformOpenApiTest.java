package org.gregochr.home.platform.web.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.responses.ApiResponses;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;
import org.junit.jupiter.api.Test;

/** What the platform adds to every service's OpenAPI document. */
class PlatformOpenApiTest {

    private static final ServiceDescriptor SERVICE = new ServiceDescriptor(ResourceKey.of("demo"));

    private static OpenAPI document(Paths paths) {
        OpenAPI openApi = new OpenAPI();
        openApi.setComponents(new Components());
        openApi.setPaths(paths);
        return openApi;
    }

    private static Paths paths() {
        Paths paths = new Paths();
        paths.addPathItem("/v1/state", new PathItem().get(new Operation()));
        paths.addPathItem("/v1/rooms/{key}/on", new PathItem().post(new Operation()));
        paths.addPathItem("/v1/rooms/{key}/light", new PathItem().put(new Operation().summary("Mine")
            .responses(new ApiResponses())));
        return paths;
    }

    @Test
    void theTitleNamesTheServiceAndTheProblemAndAcceptedSchemasAreDefined() {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        assertThat(openApi.getInfo().getTitle()).isEqualTo("demo service API");
        assertThat(openApi.getInfo().getVersion()).isEqualTo("v1");
        assertThat(openApi.getComponents().getSchemas()).containsKeys("Problem", "Accepted", "JsonNode");
    }

    @Test
    void everyOperationGetsTheProblemResponseAndEveryCommandA202And200() {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Paths paths = openApi.getPaths();
        assertThat(paths.get("/v1/state").getGet().getResponses()).containsOnlyKeys("default");
        assertThat(paths.get("/v1/rooms/{key}/on").getPost().getResponses()).containsOnlyKeys("202", "200",
            "default");
        assertThat(paths.get("/v1/rooms/{key}/light").getPut().getResponses()).containsOnlyKeys("202", "200",
            "default");
        assertThat(paths.get("/v1/state").getGet().getResponses().get("default").getContent())
            .containsKey("application/problem+json");
    }

    @Test
    void thePlatformsEndpointsGetASummaryAndAServiceSummaryAndAnExistingOneAreKept() {
        OpenAPI openApi = document(paths());
        ApiSummaries own = new ApiSummaries(Map.of("POST /v1/rooms/{key}/on", "Turn a room on",
            "PUT /v1/rooms/{key}/light", "Ignored: the operation has one"));
        new PlatformOpenApi(SERVICE, own).customise(openApi);
        Paths paths = openApi.getPaths();
        assertThat(paths.get("/v1/state").getGet().getSummary()).isEqualTo("The state of every resource");
        assertThat(paths.get("/v1/rooms/{key}/on").getPost().getSummary()).isEqualTo("Turn a room on");
        assertThat(paths.get("/v1/rooms/{key}/light").getPut().getSummary()).isEqualTo("Mine");
    }

    @Test
    void anOperationWithATypedBodyGetsARequiredBoundedIntegerSchemaAndAnExample() {
        OpenAPI openApi = document(paths());
        IntegerBody body = new IntegerBody("LightLevel", "level", 0, 100, 30);
        ApiSummaries own = new ApiSummaries(Map.of(), Map.of("PUT /v1/rooms/{key}/light", body));
        new PlatformOpenApi(SERVICE, own).customise(openApi);
        var request = openApi.getPaths().get("/v1/rooms/{key}/light").getPut().getRequestBody();
        assertThat(request.getRequired()).isTrue();
        assertThat(request.getContent().get("application/json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/LightLevel");
        var schema = openApi.getComponents().getSchemas().get("LightLevel");
        assertThat(schema.getRequired()).containsExactly("level");
        assertThat(schema.getExample()).isEqualTo(Map.of("level", 30));
        var level = (io.swagger.v3.oas.models.media.Schema<?>) schema.getProperties().get("level");
        assertThat(level.getType()).isEqualTo("integer");
        assertThat(level.getMinimum()).isEqualByComparingTo("0");
        assertThat(level.getMaximum()).isEqualByComparingTo("100");
        assertThat(openApi.getPaths().get("/v1/rooms/{key}/on").getPost().getRequestBody()).isNull();
    }

    @Test
    void anIntegerBodyAcceptsAnExampleAtEitherEndOfItsRangeAndARangeOfOne() {
        assertThat(new IntegerBody("S", "f", 0, 10, 0).example()).isZero();
        assertThat(new IntegerBody("S", "f", 0, 10, 10).example()).isEqualTo(10);
        assertThat(new IntegerBody("S", "f", 5, 5, 5).example()).isEqualTo(5);
    }

    @Test
    void anIntegerBodyMustHoldItsExample() {
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new IntegerBody("S", "f", 0, 10, 11))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new IntegerBody("S", "f", 5, 4, 5))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new IntegerBody("S", "f", 0, 10, -1))
            .isInstanceOf(IllegalArgumentException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new IntegerBody(null, "f", 0, 10, 1))
            .isInstanceOf(NullPointerException.class);
        org.assertj.core.api.Assertions.assertThatThrownBy(() -> new IntegerBody("S", null, 0, 10, 1))
            .isInstanceOf(NullPointerException.class);
    }

    @Test
    void anOperationWithNoSummaryAnywhereHasNone() {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        assertThat(openApi.getPaths().get("/v1/rooms/{key}/on").getPost().getSummary()).isNull();
    }

    @Test
    void aDocumentWithNoPathsIsStillDescribed() {
        OpenAPI openApi = document(null);
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        assertThat(openApi.getInfo().getTitle()).isEqualTo("demo service API");
    }

    @Test
    void summariesAreLookedUpByMethodAndPathAndCopied() {
        Map<String, String> source = new java.util.HashMap<>(Map.of("GET /a", "A"));
        ApiSummaries summaries = new ApiSummaries(source);
        source.put("GET /b", "B");
        assertThat(summaries.of("GET", "/a")).contains("A");
        assertThat(summaries.of("POST", "/a")).isEmpty();
        assertThat(summaries.of("GET", "/b")).isEmpty();
        assertThat(ApiSummaries.NONE.byOperation()).isEmpty();
    }
}
