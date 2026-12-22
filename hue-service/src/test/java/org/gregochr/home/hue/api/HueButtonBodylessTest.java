package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.List;
import java.util.stream.Stream;

import org.hamcrest.Matchers;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * Every hue endpoint a deck button calls answers 202 with a command id to each request-body shape Companion's Generic
 * HTTP module may send: no body and no {@code Content-Type}, an empty body declared as JSON, an empty body declared as
 * plain text, and {@code {}} as JSON. Nothing here is refused (STEP-5, "Bodyless requests in the services").
 */
class HueButtonBodylessTest extends HueApiTestBase {

    private static final List<String> BUTTONS = List.of(
        "/v1/rooms/room_1/toggle",
        "/v1/zones/zone_a/toggle",
        "/v1/scenes/room_1_scene_1/recall",
        "/v1/bridge/home/all-off",
        "/v1/rooms/room_1/on",
        "/v1/rooms/room_1/off",
        "/v1/zones/zone_a/on",
        "/v1/zones/zone_a/off",
        "/v1/rooms/room_1/brightness/up",
        "/v1/rooms/room_1/brightness/down",
        "/v1/zones/zone_a/brightness/up",
        "/v1/zones/zone_a/brightness/down");

    private static final List<String> SHAPES = List.of("none", "empty-json", "empty-text", "empty-object");

    static Stream<Arguments> buttonsAndShapes() {
        return BUTTONS.stream().flatMap(path -> SHAPES.stream().map(shape -> Arguments.of(path, shape)));
    }

    private static MockHttpServletRequestBuilder withShape(String path, String shape) {
        MockHttpServletRequestBuilder builder = post(path).with(request -> {
            request.setContent(new byte[0]);
            return request;
        });
        return switch (shape) {
            case "none" -> builder;
            case "empty-json" -> builder.contentType(MediaType.APPLICATION_JSON);
            case "empty-text" -> builder.contentType(MediaType.TEXT_PLAIN);
            case "empty-object" -> json(post(path), "{}");
            default -> throw new IllegalArgumentException(shape);
        };
    }

    @ParameterizedTest(name = "{0} with {1}")
    @MethodSource("buttonsAndShapes")
    void everyButtonAcceptsEveryShape(String path, String shape) throws Exception {
        mvc.perform(withShape(path, shape)).andExpect(status().isAccepted())
            .andExpect(header().string("Location", Matchers.startsWith("/v1/commands/")))
            .andExpect(jsonPath("$.commandId").isNotEmpty());
    }
}
