package org.gregochr.home.platform.web.openapi;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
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
import org.gregochr.home.platform.web.openapi.ObjectSpec.Alternative;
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
        assertThat(openApi.getComponents().getSchemas()).containsKeys("Problem", "Accepted");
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
    void aRampEndpointDocumentsItsRunningAnswerItsCancelledAnswerAndItsProblems() {
        Paths ramps = new Paths();
        ramps.addPathItem("/v1/rooms/{key}/ramp", new PathItem().post(new Operation()).delete(new Operation()));
        OpenAPI openApi = document(ramps);
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);
        PathItem ramp = openApi.getPaths().get("/v1/rooms/{key}/ramp");

        ApiResponses post = ramp.getPost().getResponses();
        assertThat(post).containsOnlyKeys("202", "200", "404", "409", "503", "default");
        assertThat(post.get("202").getHeaders()).containsOnlyKeys("Preference-Applied");
        assertThat(post.get("202").getHeaders().get("Preference-Applied").getDescription()).contains("wait");
        assertThat(post.get("202").getHeaders().get("Preference-Applied").getSchema().getTypes())
            .containsExactly("string");
        assertThat(post.get("202").getDescription()).contains("running");
        assertThat(post.get("202").getContent().get("application/json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/Accepted");
        assertThat(post.get("200").getContent().get("application/json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/CommandWire");
        assertThat(post.get("409").getContent().get("application/problem+json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/Problem");
        ApiResponses delete = ramp.getDelete().getResponses();
        assertThat(delete).containsOnlyKeys("200", "404", "409", "default");
        assertThat(delete.get("200").getContent().get("application/json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/CommandWire");
        assertThat(delete.get("200").getDescription()).contains("cancelled");
        assertThat(delete.get("404").getContent()).containsKey("application/problem+json");
    }

    @Test
    void aCommandThatIsNotARampGetsNoRampAnswers() {
        Paths other = new Paths();
        other.addPathItem("/v1/rooms/{key}/on", new PathItem().post(new Operation()));
        OpenAPI openApi = document(other);
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(openApi);

        assertThat(openApi.getPaths().get("/v1/rooms/{key}/on").getPost().getResponses()).doesNotContainKeys("404",
            "409", "503");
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
        ObjectSpec body = ObjectSpec.of("LightLevel", FieldSpec.integer("level").required().range(0, 100))
            .example(Map.of("level", 30));
        ApiSummaries own = new ApiSummaries(Map.of(), Map.of("PUT /v1/rooms/{key}/light", BodySpec.required(body)));
        new PlatformOpenApi(SERVICE, own).customise(openApi);
        var request = openApi.getPaths().get("/v1/rooms/{key}/light").getPut().getRequestBody();
        assertThat(request.getRequired()).isTrue();
        assertThat(request.getContent().get("application/json").getSchema().get$ref())
            .isEqualTo("#/components/schemas/LightLevel");
        var schema = openApi.getComponents().getSchemas().get("LightLevel");
        assertThat(schema.getRequired()).containsExactly("level");
        assertThat(schema.getExamples()).containsExactly(Map.of("level", 30));
        var level = (Schema<?>) schema.getProperties().get("level");
        assertThat(level.getTypes()).containsExactly("integer");
        assertThat(level.getFormat()).isEqualTo("int32");
        assertThat(level.getMinimum()).isEqualByComparingTo("0");
        assertThat(level.getMaximum()).isEqualByComparingTo("100");
        assertThat(openApi.getPaths().get("/v1/rooms/{key}/on").getPost().getRequestBody()).isNull();
    }

    @Test
    void anOptionalBodyIsNotMarkedRequired() {
        OpenAPI openApi = document(paths());
        ObjectSpec body = ObjectSpec.of("Fade", FieldSpec.integer("transitionMs"));
        new PlatformOpenApi(SERVICE, new ApiSummaries(Map.of(), Map.of("POST /v1/rooms/{key}/on",
            BodySpec.optional(body)))).customise(openApi);
        var request = openApi.getPaths().get("/v1/rooms/{key}/on").getPost().getRequestBody();
        assertThat(request.getRequired()).isFalse();
        assertThat(openApi.getComponents().getSchemas().get("Fade").getRequired()).isNull();
    }

    private static Schema<?> property(OpenAPI openApi, String schema, String name) {
        return (Schema<?>) openApi.getComponents().getSchemas().get(schema).getProperties().get(name);
    }

    private static OpenAPI withBody(ObjectSpec body) {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, new ApiSummaries(Map.of(), Map.of("POST /v1/rooms/{key}/on",
            BodySpec.optional(body)))).customise(openApi);
        return openApi;
    }

    @Test
    void aNullableFieldHasItsTypeAndNullAndAnEnumHoldsNullToo() {
        OpenAPI openApi = withBody(ObjectSpec.of("Nul",
            FieldSpec.integer("n").nullable().range(1, 5),
            FieldSpec.string("mode").nullable().oneOf("a", "b"),
            FieldSpec.string("plain").oneOf("c")));
        assertThat(property(openApi, "Nul", "n").getTypes()).containsExactly("integer", "null");
        assertThat(property(openApi, "Nul", "n").getDescription()).isEqualTo("A JSON integer: 30.0 is refused.");
        assertThat(property(openApi, "Nul", "mode").getTypes()).containsExactly("string", "null");
        assertThat(new ArrayList<Object>(property(openApi, "Nul", "mode").getEnum())).containsExactly("a", "b", null);
        assertThat(new ArrayList<Object>(property(openApi, "Nul", "plain").getEnum())).containsExactly("c");
        assertThat(property(openApi, "Nul", "plain").getTypes()).containsExactly("string");
        assertThat(openApi.getComponents().getSchemas().get("Nul").getRequired()).isNull();
    }

    @Test
    void everyKindOfFieldIsDescribedWithItsLimits() {
        ObjectSpec inner = ObjectSpec.of("Inner", FieldSpec.bool("flag"));
        OpenAPI openApi = withBody(ObjectSpec.of("Kinds",
            FieldSpec.number("level").above(0, 100).describe("Percent"),
            FieldSpec.strings("rooms").maxItems(32),
            FieldSpec.string("url").maxLength(2048).minLength(1),
            FieldSpec.dateTime("at").nullable(),
            FieldSpec.bool("on"),
            FieldSpec.object("inner", inner).describe("The inner"),
            FieldSpec.object("maybe", inner).nullable(),
            FieldSpec.objects("many", ObjectSpec.of("Each", FieldSpec.bool("x"))).describe("Several"))
            .describe("All the kinds"));
        var schemas = openApi.getComponents().getSchemas();
        assertThat(schemas.get("Kinds").getDescription()).isEqualTo("All the kinds");
        assertThat(schemas.get("Kinds").getTypes()).containsExactly("object");
        assertThat(property(openApi, "Kinds", "level").getTypes()).containsExactly("number");
        assertThat(property(openApi, "Kinds", "level").getExclusiveMinimumValue()).isEqualByComparingTo("0");
        assertThat(property(openApi, "Kinds", "level").getMinimum()).isNull();
        assertThat(property(openApi, "Kinds", "level").getMaximum()).isEqualByComparingTo("100");
        assertThat(property(openApi, "Kinds", "level").getDescription()).isEqualTo("Percent");
        assertThat(property(openApi, "Kinds", "rooms").getTypes()).containsExactly("array");
        assertThat(property(openApi, "Kinds", "rooms").getMaxItems()).isEqualTo(32);
        assertThat(property(openApi, "Kinds", "rooms").getItems().getType()).isEqualTo("string");
        assertThat(property(openApi, "Kinds", "url").getMaxLength()).isEqualTo(2048);
        assertThat(property(openApi, "Kinds", "url").getMinLength()).isEqualTo(1);
        assertThat(property(openApi, "Kinds", "at").getFormat()).isEqualTo("date-time");
        assertThat(property(openApi, "Kinds", "at").getTypes()).containsExactly("string", "null");
        assertThat(property(openApi, "Kinds", "on").getTypes()).containsExactly("boolean");
        assertThat(property(openApi, "Kinds", "inner").get$ref()).isEqualTo("#/components/schemas/Inner");
        assertThat(property(openApi, "Kinds", "inner").getDescription()).isEqualTo("The inner");
        assertThat(property(openApi, "Kinds", "maybe").getAnyOf()).hasSize(2);
        assertThat(property(openApi, "Kinds", "maybe").getAnyOf().get(0).get$ref())
            .isEqualTo("#/components/schemas/Inner");
        assertThat(property(openApi, "Kinds", "maybe").getAnyOf().get(1).getTypes()).containsExactly("null");
        assertThat(property(openApi, "Kinds", "many").getTypes()).containsExactly("array");
        assertThat(property(openApi, "Kinds", "many").getItems().get$ref()).isEqualTo("#/components/schemas/Each");
        assertThat(property(openApi, "Kinds", "many").getDescription()).isEqualTo("Several");
        assertThat(schemas).containsKeys("Inner", "Each");
    }

    @Test
    void aRuleThatOneOfSeveralSetsOfFieldsIsGivenIsAnAnyOfOrAOneOfOfRequiredLists() {
        ObjectSpec any = ObjectSpec.of("Any", FieldSpec.bool("a"), FieldSpec.bool("b"))
            .atLeastOneOf(List.of(Alternative.having("a"), Alternative.having("b")));
        ObjectSpec one = ObjectSpec.of("One", FieldSpec.bool("a"), FieldSpec.bool("b"))
            .exactlyOneOf(List.of(Alternative.having("a").without("b"), Alternative.having("a", "b")))
            .refusing(List.of(Alternative.having("b").where("a", false)));
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, new ApiSummaries(Map.of(), Map.of("POST /v1/rooms/{key}/on",
            BodySpec.optional(any), "PUT /v1/rooms/{key}/light", BodySpec.required(one)))).customise(openApi);
        var schemas = openApi.getComponents().getSchemas();
        assertThat(schemas.get("Any").getAnyOf()).extracting(set -> ((Schema<?>) set).getRequired())
            .containsExactly(List.of("a"), List.of("b"));
        assertThat(schemas.get("Any").getOneOf()).isNull();
        assertThat(schemas.get("One").getOneOf()).extracting(set -> ((Schema<?>) set).getRequired())
            .containsExactly(List.of("a"), List.of("a", "b"));
        assertThat(schemas.get("One").getAnyOf()).isNull();
        Schema<?> first = (Schema<?>) schemas.get("One").getOneOf().get(0);
        assertThat(first.getRequired()).containsExactly("a");
        assertThat(((Schema<?>) first.getProperties().get("a")).getNot().getTypes()).containsExactly("null");
        assertThat(((Schema<?>) first.getProperties().get("b")).getTypes()).containsExactly("null");
        assertThat(first.getRequired()).doesNotContain("b");
        Schema<?> refused = (Schema<?>) schemas.get("One").getNot().getAnyOf().get(0);
        assertThat(refused.getRequired()).containsExactlyInAnyOrder("b", "a");
        assertThat(((Schema<?>) refused.getProperties().get("a")).getConst()).isEqualTo(false);
        assertThat(((Schema<?>) refused.getProperties().get("b")).getNot().getTypes()).containsExactly("null");
        assertThat(ObjectSpec.of("Plain").alternatives().isNone()).isTrue();
    }

    @Test
    void theStateWireNamesTheReportedAndDesiredSchemasOfEachKindOfResource() {
        OpenAPI openApi = document(paths());
        openApi.getComponents().addSchemas("StateWire", new Schema<>().types(java.util.Set.of("object"))
            .addProperty("pendingCommandId", new Schema<>().types(java.util.Set.of("string")))
            .addProperty("reported", new Schema<>()).addProperty("desired", new Schema<>()));
        ObjectSpec reported = ObjectSpec.of("RoomReported", FieldSpec.string("id").required());
        ObjectSpec desired = ObjectSpec.of("RoomDesired", FieldSpec.object("volume", ObjectSpec.of("VolumeDesired",
            FieldSpec.integer("volume"))));
        ObjectSpec status = ObjectSpec.of("StatusReported", FieldSpec.bool("online").required());
        ApiSummaries own = new ApiSummaries(Map.of(), Map.of(),
            List.of(StateSpec.of(reported, desired), StateSpec.reportedOnly(status)));
        new PlatformOpenApi(SERVICE, own).customise(openApi);

        var schemas = openApi.getComponents().getSchemas();
        assertThat(schemas).containsKeys("RoomReported", "RoomDesired", "VolumeDesired", "StatusReported");
        var wire = schemas.get("StateWire");
        assertThat(property(openApi, "StateWire", "reported").getAnyOf())
            .extracting(alternative -> ((Schema<?>) alternative).get$ref())
            .containsExactly("#/components/schemas/RoomReported", "#/components/schemas/StatusReported", null);
        assertThat(property(openApi, "StateWire", "reported").getAnyOf().get(2).getTypes()).containsExactly("null");
        assertThat(property(openApi, "StateWire", "pendingCommandId").getTypes()).containsExactly("string", "null");
        var desiredAnyOf = property(openApi, "StateWire", "desired").getAnyOf();
        assertThat(desiredAnyOf).hasSize(2);
        assertThat(desiredAnyOf.get(0).get$ref()).isEqualTo("#/components/schemas/RoomDesired");
        assertThat(desiredAnyOf.get(1).getTypes()).containsExactly("null");
        assertThat(wire.getProperties()).containsKey("pendingCommandId");
    }

    @Test
    void aServiceWithNoDesiredStateLeavesTheWiresDesiredMemberAlone() {
        OpenAPI openApi = document(paths());
        openApi.getComponents().addSchemas("StateWire", new Schema<>().addProperty("desired", new Schema<>()
            .description("untouched")));
        new PlatformOpenApi(SERVICE, new ApiSummaries(Map.of(), Map.of(), List.of(StateSpec.reportedOnly(
            ObjectSpec.of("OnlyReported", FieldSpec.bool("online")))))).customise(openApi);
        assertThat(property(openApi, "StateWire", "desired").getDescription()).isEqualTo("untouched");
        assertThat(property(openApi, "StateWire", "reported").getAnyOf()).hasSize(2);
    }

    @Test
    void statesAreDescribedEvenWhenTheDocumentHasNoStateWireAndNoStatesChangeNothing() {
        OpenAPI openApi = document(paths());
        new PlatformOpenApi(SERVICE, new ApiSummaries(Map.of(), Map.of(), List.of(StateSpec.reportedOnly(
            ObjectSpec.of("Lonely", FieldSpec.bool("online")))))).customise(openApi);
        assertThat(openApi.getComponents().getSchemas()).containsKey("Lonely").doesNotContainKey("StateWire");

        OpenAPI plain = document(paths());
        plain.getComponents().addSchemas("StateWire", new Schema<>().addProperty("reported", new Schema<>()
            .description("untouched")));
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(plain);
        assertThat(property(plain, "StateWire", "reported").getDescription()).isEqualTo("untouched");
    }

    @Test
    void theEmptyJsonNodeSchemaSpringdocAddsIsDroppedOnlyWhileNothingRefersToIt() {
        OpenAPI orphan = document(paths());
        orphan.getComponents().addSchemas("JsonNode", new Schema<>());
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(orphan);
        assertThat(orphan.getComponents().getSchemas()).doesNotContainKey("JsonNode");

        OpenAPI used = document(paths());
        used.getComponents().addSchemas("JsonNode", new Schema<>());
        used.getComponents().addSchemas("Holder", new Schema<>().addProperty("x",
            new Schema<>().$ref("#/components/schemas/JsonNode")));
        new PlatformOpenApi(SERVICE, ApiSummaries.NONE).customise(used);
        assertThat(used.getComponents().getSchemas()).containsKey("JsonNode");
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
