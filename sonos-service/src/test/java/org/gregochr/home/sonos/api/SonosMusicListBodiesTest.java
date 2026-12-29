package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The play bodies the deck sends are accepted by the item endpoint. They are read from the file deck-adapter's
 * {@code PlayBodyExampleTest} proves it writes (docs/STEP-12B.md section 5), with the braces and the volume a button
 * puts around them.
 */
class SonosMusicListBodiesTest extends SonosApiTestBase {

    private static final Path EXAMPLES =
        Path.of("..", "deck-adapter", "src", "test", "resources", "play-bodies.example.json");

    @Test
    void eachBodyTheDeckSendsIs202() throws Exception {
        List<String> bodies = bodies();
        assertThat(bodies).hasSizeGreaterThanOrEqualTo(3);

        for (String play : bodies) {
            mvc.perform(json(post("/v1/rooms/room_1/item"), "{" + play + ",\"volume\":15}"))
                .andExpect(status().isAccepted());
        }
    }

    private static List<String> bodies() throws IOException {
        List<String> bodies = new ArrayList<>();
        for (JsonNode example : JsonMapper.builder().build().readTree(Files.readString(EXAMPLES))) {
            bodies.add(example.path("play").asString());
        }
        return bodies;
    }
}
