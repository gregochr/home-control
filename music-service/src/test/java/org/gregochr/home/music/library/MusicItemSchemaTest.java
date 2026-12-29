package org.gregochr.home.music.library;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Set;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The committed schema names every music service and kind of item the list accepts, so that a generated client can read
 * every entry. A new one without its schema fails here.
 */
class MusicItemSchemaTest {

    /** An id of each shape there is; a new kind of item with another shape needs one here. */
    private static final List<String> IDS = List.of("1", "pl.0123456789abcdef0123456789abcdef", "global_svc_1");

    private static List<String> values(JsonNode schema) {
        List<String> values = new ArrayList<>();
        schema.path("enum").forEach(value -> values.add(value.asString()));
        return values;
    }

    private static boolean accepted(MusicItem.Provider provider, MusicItem.Type type) {
        return IDS.stream().anyMatch(id -> Lists.parse("entries:\n  a: { name: A, item: { provider: "
            + provider.label() + ", type: " + type.label() + ", id: " + id + " } }\n").right());
    }

    @Test
    void theItemSchemaNamesWhatTheListAccepts() throws IOException {
        Set<String> providers = new LinkedHashSet<>();
        Set<String> types = new LinkedHashSet<>();
        for (MusicItem.Provider provider : MusicItem.Provider.values()) {
            for (MusicItem.Type type : MusicItem.Type.values()) {
                if (accepted(provider, type)) {
                    providers.add(provider.label());
                    types.add(type.label());
                }
            }
        }

        JsonNode item = JsonMapper.builder().build().readTree(Files.readString(Path.of("openapi.json")))
            .path("components").path("schemas").path("MusicItem").path("properties");

        assertThat(providers).isNotEmpty();
        assertThat(values(item.path("provider"))).containsExactlyInAnyOrderElementsOf(providers);
        assertThat(values(item.path("type"))).containsExactlyInAnyOrderElementsOf(types);
    }
}
