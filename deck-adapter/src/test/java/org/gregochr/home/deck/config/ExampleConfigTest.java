package org.gregochr.home.deck.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.URI;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableNames;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/**
 * The {@code deck} section of the repository's {@code config.example.yaml}, bound through the real
 * {@link DeckProperties} and checked by the real {@link DeckLayout} rules, so that an example the adapter would
 * refuse at start-up (a wrong property name, a URL that is not {@code 127.0.0.1}) fails the build.
 */
class ExampleConfigTest {

    private static final Path EXAMPLE = Path.of("..", "config.example.yaml");

    @Test
    void theExampleDeckSectionBindsAndPassesEveryLayoutRule() throws IOException {
        DeckLayout layout = bind().layout();

        assertThat(layout.companionUrl()).isEqualTo(URI.create("http://127.0.0.1:8000"));
        assertThat(layout.sonosUrl()).isEqualTo(URI.create("http://127.0.0.1:8781"));
        assertThat(layout.hueUrl()).isEqualTo(URI.create("http://127.0.0.1:8782"));
        assertThat(layout.clientId()).isEqualTo("deck");
        assertThat(layout.resyncPeriod()).isEqualTo(Duration.ofSeconds(60));
        assertThat(layout.syncPeriod()).isEqualTo(Duration.ofSeconds(15));
        assertThat(layout.sonosRooms()).containsExactly("lounge");
        assertThat(layout.hueRooms()).isEmpty();
        assertThat(layout.hueZones()).containsExactly("lounge");
        assertThat(layout.hueScenes()).containsExactly("lounge_relax");
        assertThat(layout.musicUrl()).isEqualTo(URI.create("http://127.0.0.1:8785"));
        assertThat(layout.musicEntries()).containsExactly("calm", "dinner");
    }

    @Test
    void theExampleProducesTheVariablesDocumentedInSetup() throws IOException {
        List<String> names = VariableNames.all(bind().layout());

        assertThat(names).containsExactly("deck_sync_ts", "deck_last_error", "hue_online", "hue_link",
            "hue_sync_ts", "sonos_online", "sonos_link", "sonos_sync_ts", "music_online", "music_link",
            "music_sync_ts",
            "hue_zone_lounge_on", "hue_zone_lounge_brightness", "hue_scene_lounge_relax_active",
            "sonos_room_lounge_online", "sonos_room_lounge_playing", "sonos_room_lounge_grouped",
            "sonos_room_lounge_muted", "sonos_room_lounge_volume", "sonos_room_lounge_track",
            "sonos_room_lounge_favourite", "sonos_room_lounge_item",
            "music_calm_name", "music_calm_item", "music_calm_play", "music_dinner_name", "music_dinner_item",
            "music_dinner_play");
    }

    private static DeckProperties bind() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(EXAMPLE));
        // Strict: a key under deck that no property takes (resync-seconds, once) fails instead of being ignored.
        return new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("deck",
            Bindable.of(DeckProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();
    }
}
