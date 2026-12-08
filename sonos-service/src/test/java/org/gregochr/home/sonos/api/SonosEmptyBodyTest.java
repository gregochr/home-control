package org.gregochr.home.sonos.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * An empty body is no body, whatever its {@code Content-Type}: the two Sonos endpoints that need a body answer 400
 * {@code invalid-request} to a request that declares {@code Content-Length: 0}, never 415. The starter's filter does
 * it; this proves it against the real controllers.
 */
class SonosEmptyBodyTest extends SonosApiTestBase {

    private static final String[] PATHS = {"/v1/rooms/room_1/volume", "/v1/rooms/room_1/group-volume"};
    private static final String[] TYPES = {MediaType.TEXT_PLAIN_VALUE, MediaType.APPLICATION_JSON_VALUE, null};

    private static MockHttpServletRequestBuilder empty(String path, String contentType) {
        MockHttpServletRequestBuilder builder = put(path).with(request -> {
            request.setContent(new byte[0]);
            return request;
        });
        return contentType == null ? builder : builder.contentType(contentType);
    }

    @Test
    void anEmptyBodyIs400InvalidRequestNeverA415() throws Exception {
        for (String path : PATHS) {
            for (String type : TYPES) {
                mvc.perform(empty(path, type)).andExpect(status().isBadRequest())
                    .andExpect(jsonPath("$.type").value(PROBLEM + "invalid-request"));
            }
        }
    }
}
