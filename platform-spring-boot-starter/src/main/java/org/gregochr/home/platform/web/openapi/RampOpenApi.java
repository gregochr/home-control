package org.gregochr.home.platform.web.openapi;

import io.swagger.v3.oas.models.Operation;
import io.swagger.v3.oas.models.PathItem;
import io.swagger.v3.oas.models.headers.Header;
import io.swagger.v3.oas.models.media.Content;
import io.swagger.v3.oas.models.media.MediaType;
import io.swagger.v3.oas.models.media.Schema;
import io.swagger.v3.oas.models.media.StringSchema;
import io.swagger.v3.oas.models.responses.ApiResponse;
import io.swagger.v3.oas.models.responses.ApiResponses;

/**
 * What a ramp endpoint answers beyond the generic command answers. {@code POST} answers 202 with the status
 * {@code running} and {@code Preference-Applied: wait} once the ramp has started, when {@code Prefer: wait} was sent
 * (or the final status, with 200, if the ramp had ended by then). {@code DELETE} answers the cancelled ramp's command.
 * It has no 503 (device-offline): it is synchronous, calls no device and works while the device is offline.
 */
final class RampOpenApi {

    private static final String JSON = "application/json";
    private static final String SCHEMAS = "#/components/schemas/";

    private RampOpenApi() {
    }

    static void describe(Operation operation, PathItem.HttpMethod method) {
        if (operation.getResponses() == null) {
            operation.setResponses(new ApiResponses());
        }
        ApiResponses answers = operation.getResponses();
        if (method == PathItem.HttpMethod.POST) {
            answers.addApiResponse("202", new ApiResponse().description("The ramp was accepted; its outcome is at "
                + "the Location header. With Prefer: wait it answers once the ramp has started, with the status "
                + "running and Preference-Applied: wait; it never waits for the fade to end")
                .content(json(JSON, PlatformOpenApi.ACCEPTED)).addHeaderObject("Preference-Applied",
                    new Header().description("wait, when Prefer: wait was honoured").schema(new StringSchema())));
            answers.addApiResponse("200", new ApiResponse().description("With Prefer: wait, if the ramp had already "
                + "ended: its final status").content(json(JSON, PlatformOpenApi.COMMAND)));
            answers.addApiResponse("409", problem("A conflict, with a reason such as ramp-limit"));
            answers.addApiResponse("503", problem("The device is offline (device-offline)"));
        } else {
            answers.addApiResponse("200", new ApiResponse().description("The ramp was cancelled; the command of the "
                + "ramp, with the outcome cancelled and the reason deleted").content(json(JSON,
                    PlatformOpenApi.COMMAND)));
            answers.addApiResponse("409", problem("The ramp is already ending and can no longer be cancelled "
                + "(ramp-ending)"));
        }
        answers.addApiResponse("404", problem(method == PathItem.HttpMethod.DELETE
            ? "There is no ramp on the resource, or none with that rampKey (no-ramp)" : "No such room or zone"));
    }

    private static ApiResponse problem(String description) {
        return new ApiResponse().description(description).content(json(PlatformOpenApi.PROBLEM_JSON,
            PlatformOpenApi.PROBLEM));
    }

    private static Content json(String mediaType, String schema) {
        return new Content().addMediaType(mediaType, new MediaType().schema(new Schema<>().$ref(SCHEMAS + schema)));
    }
}
