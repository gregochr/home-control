package org.gregochr.home.platform.web.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import io.swagger.v3.oas.models.Components;
import io.swagger.v3.oas.models.OpenAPI;
import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.Paths;
import io.swagger.v3.oas.models.media.ObjectSchema;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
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

    private static List<String> enumOf(Object schema) {
        return ((Schema<?>) schema).getEnum().stream().map(String::valueOf).toList();
    }

    private static OpenAPI documentWithGeneratedWireSchemas() {
        OpenAPI openApi = document(paths());
        openApi.getComponents().addSchemas("StateWire", new ObjectSchema()
            .addProperty("reported", new Schema<>()).addProperty("desired", new ObjectSchema())
            .addProperty("pendingCommandId", new StringSchema()));
        openApi.getComponents().addSchemas("CommandWire", new ObjectSchema()
            .addProperty("status", new StringSchema()).addProperty("intoCommandId", new StringSchema()));
        return openApi;
    }

    @Test
    void theStateSchemaGetsARequiredNullableRampThatPointsAtTheRampSchema() {
        OpenAPI openApi = documentWithGeneratedWireSchemas();
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Schema<?> state = openApi.getComponents().getSchemas().get("StateWire");
        assertThat(state.getRequired()).containsExactlyInAnyOrder("reported", "desired", "pendingCommandId", "ramp");
        Schema<?> ramp = (Schema<?>) state.getProperties().get("ramp");
        assertThat(ramp.getAnyOf()).hasSize(2);
        assertThat(ramp.getAnyOf().get(0).get$ref()).isEqualTo("#/components/schemas/RampWire");
        assertThat(ramp.getAnyOf().get(1).getTypes()).containsExactly("null");
    }

    @Test
    void desiredAndPendingCommandIdAreNullableBecauseTheyAreRequired() {
        OpenAPI openApi = documentWithGeneratedWireSchemas();
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Schema<?> state = openApi.getComponents().getSchemas().get("StateWire");
        Schema<?> desired = (Schema<?>) state.getProperties().get("desired");
        Schema<?> pending = (Schema<?>) state.getProperties().get("pendingCommandId");
        assertThat(desired.getTypes()).containsExactly("object", "null");
        assertThat(pending.getTypes()).containsExactly("string", "null");
        assertThat(desired.getType()).isNull();
        assertThat(pending.getType()).isNull();
        assertThat(state.getRequired()).contains("desired", "pendingCommandId");
    }

    @Test
    void theRampValuesCarryTheEventSchemasConstraints() {
        OpenAPI openApi = documentWithGeneratedWireSchemas();
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Schema<?> ramp = openApi.getComponents().getSchemas().get("RampWire");
        for (String level : List.of("from", "to")) {
            Schema<?> value = (Schema<?>) ramp.getProperties().get(level);
            assertThat(value.getMinimum()).isEqualByComparingTo("0");
            assertThat(value.getMaximum()).isEqualByComparingTo("100");
        }
        assertThat(((Schema<?>) ramp.getProperties().get("from")).getDescription()).contains("volume level");
        for (String mirek : List.of("mirekFrom", "mirekTo")) {
            Schema<?> value = (Schema<?>) ramp.getProperties().get(mirek);
            assertThat(value.getMinimum()).isEqualByComparingTo("153");
            assertThat(value.getMaximum()).isEqualByComparingTo("500");
        }
        assertThat(((Schema<?>) ramp.getProperties().get("durationMs")).getMinimum()).isEqualByComparingTo("0");
        Schema<?> problem = openApi.getComponents().getSchemas().get("LastProblemWire");
        assertThat(((Schema<?>) problem.getProperties().get("type")).getPattern())
            .isEqualTo("^urn:home-control:problem:[a-z-]+$");
    }

    @Test
    void theRampSchemaRequiresEveryMemberAndAllowsNullWhereItDoesNotApply() {
        OpenAPI openApi = documentWithGeneratedWireSchemas();
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Schema<?> ramp = openApi.getComponents().getSchemas().get("RampWire");
        assertThat(ramp.getRequired()).containsExactlyInAnyOrderElementsOf(ramp.getProperties().keySet());
        assertThat(ramp.getProperties()).containsOnlyKeys("commandId", "rampKey", "curve", "from", "to", "mirekFrom",
            "mirekTo", "durationMs", "startAt", "endAt", "thenOff", "state", "failures", "lastProblem");
        assertThat(enumOf(ramp.getProperties().get("curve"))).containsExactly("cubic", "linear", "logarithmic",
            "wake");
        assertThat(((Schema<?>) ramp.getProperties().get("mirekFrom")).getTypes()).containsExactly("integer", "null");
        assertThat(((Schema<?>) ramp.getProperties().get("mirekTo")).getTypes()).containsExactly("integer", "null");
        Schema<?> lastProblem = (Schema<?>) ramp.getProperties().get("lastProblem");
        assertThat(lastProblem.getAnyOf().get(0).get$ref()).isEqualTo("#/components/schemas/LastProblemWire");
        assertThat(lastProblem.getAnyOf().get(1).getTypes()).containsExactly("null");
        Schema<?> problem = openApi.getComponents().getSchemas().get("LastProblemWire");
        assertThat(problem.getRequired()).containsExactlyInAnyOrder("type", "failedStep");
        assertThat(((Schema<?>) problem.getProperties().get("failedStep")).getTypes())
            .containsExactly("string", "null");
    }

    @Test
    void theCommandSchemaGetsTheCancelReasonListedInItsDescriptionAndByCommandId() {
        OpenAPI openApi = documentWithGeneratedWireSchemas();
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        Schema<?> command = openApi.getComponents().getSchemas().get("CommandWire");
        Schema<?> reason = (Schema<?>) command.getProperties().get("cancelReason");
        assertThat(reason.getEnum()).isNull();
        assertThat(reason.getType()).isEqualTo("string");
        assertThat(reason.getDescription()).contains("replaced, deleted, overridden, all-off, external-change, "
            + "paused, device-offline, resource-gone").contains("tolerate values they do not know");
        assertThat(((Schema<?>) command.getProperties().get("byCommandId")).getType()).isEqualTo("string");
        assertThat(command.getRequired()).isNull();
    }

    @Test
    void aDocumentWithNoStateOrCommandSchemaStillGetsTheRampSchemasAndInventsNothingElse() {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        assertThat(openApi.getComponents().getSchemas()).containsKeys("RampWire", "LastProblemWire")
            .doesNotContainKeys("StateWire", "CommandWire");
    }
}
