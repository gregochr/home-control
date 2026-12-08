package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.stream.Stream;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * An empty body is no body, whatever its {@code Content-Type}: every hue endpoint with an optional body answers 202
 * to a request that declares {@code Content-Length: 0}, never 415, and {@code light}, whose body is required, answers
 * its usual 400. The starter's filter does it; this proves it against the real controllers.
 */
class HueEmptyBodyTest extends HueApiTestBase {

    static Stream<Arguments> optionalBodyEndpoints() {
        return Stream.of(
            Arguments.of("/v1/rooms/room_1/on"),
            Arguments.of("/v1/zones/zone_a/off"),
            Arguments.of("/v1/rooms/room_1/toggle"),
            Arguments.of("/v1/scenes/room_1_scene_1/recall"),
            Arguments.of("/v1/bridge/home/all-off"));
    }

    private static MockHttpServletRequestBuilder empty(MockHttpServletRequestBuilder builder, String contentType) {
        MockHttpServletRequestBuilder declared = builder.with(request -> {
            request.setContent(new byte[0]);
            return request;
        });
        return contentType == null ? declared : declared.contentType(contentType);
    }

    @ParameterizedTest
    @MethodSource("optionalBodyEndpoints")
    void anEmptyTextBodyIs202(String path) throws Exception {
        mvc.perform(empty(post(path), MediaType.TEXT_PLAIN_VALUE)).andExpect(status().isAccepted());
    }

    @ParameterizedTest
    @MethodSource("optionalBodyEndpoints")
    void anEmptyJsonBodyIs202(String path) throws Exception {
        mvc.perform(empty(post(path), MediaType.APPLICATION_JSON_VALUE)).andExpect(status().isAccepted());
    }

    @ParameterizedTest
    @MethodSource("optionalBodyEndpoints")
    void noBodyAndNoContentTypeIs202(String path) throws Exception {
        mvc.perform(empty(post(path), null)).andExpect(status().isAccepted());
    }

    @ParameterizedTest
    @MethodSource("optionalBodyEndpoints")
    void anEmptyJsonObjectIs202(String path) throws Exception {
        mvc.perform(json(post(path), "{}")).andExpect(status().isAccepted());
    }

    @Test
    void lightRefusesAnEmptyBodyWithItsUsual400WhateverTheContentType() throws Exception {
        for (String contentType : new String[] {MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_JSON_VALUE, null}) {
            mvc.perform(empty(put("/v1/rooms/room_1/light"), contentType)).andExpect(status().isBadRequest())
                .andExpect(jsonPath("$.type").value(PROBLEM + "invalid-request"));
        }
    }

    @Test
    void restoreNeedsItsTimingSoAnEmptyBodyIsItsUsual400WhateverTheContentTypeNeverA415() throws Exception {
        for (String contentType : new String[] {MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_JSON_VALUE, null}) {
            mvc.perform(empty(post("/v1/rooms/room_1/snapshot/restore"), contentType))
                .andExpect(status().isBadRequest()).andExpect(jsonPath("$.type").value(PROBLEM + "invalid-request"));
        }
    }
}
