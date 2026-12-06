package org.gregochr.home.hue.bridge;

import java.io.IOException;
import java.io.InputStream;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;

import tools.jackson.databind.JsonNode;

/** Loads the sanitised saved responses under {@code hue/fixtures/}. */
final class Fixtures {

    static final String RESOURCES = "resources.json";
    static final String EVENT_UPDATE = "eventstream-update.json";

    private Fixtures() {
    }

    static String text(String name) {
        try (InputStream in = Fixtures.class.getResourceAsStream("/hue/fixtures/" + name)) {
            if (in == null) {
                throw new IllegalStateException("No fixture " + name);
            }
            return new String(in.readAllBytes(), StandardCharsets.UTF_8);
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    static JsonNode json(String name) {
        return BridgeJson.mapper().readTree(text(name));
    }
}
