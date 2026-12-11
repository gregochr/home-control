package org.gregochr.home.hue.api;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.hamcrest.Matchers;
import org.junit.jupiter.api.Test;
import org.springframework.http.MediaType;

/**
 * A route that takes no body ignores one, as docs/API.md says: a non-empty plain-text body on {@code snapshot} is
 * neither 415 nor 400.
 */
class HueBodylessRouteIgnoresBodyTest extends HueApiTestBase {

    @Test
    void aNonEmptyTextBodyOnABodylessRouteIsIgnored() throws Exception {
        mvc.perform(post("/v1/rooms/room_1/snapshot").contentType(MediaType.TEXT_PLAIN).content("not json"))
            .andExpect(status().isAccepted())
            .andExpect(header().string("Location", Matchers.startsWith("/v1/commands/")));
    }
}
