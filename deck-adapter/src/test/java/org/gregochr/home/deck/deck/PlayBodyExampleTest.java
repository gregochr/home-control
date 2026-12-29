package org.gregochr.home.deck.deck;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;
import java.util.Properties;

import org.gregochr.home.platform.core.media.MusicItem;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * {@code play-bodies.example.json} is what {@link PlayBody} writes, character for character. sonos-service's test posts
 * the same file, so that what it accepts is what the deck sends.
 */
class PlayBodyExampleTest {

    private static List<JsonNode> examples() {
        try {
            List<JsonNode> examples = new ArrayList<>();
            JsonMapper.builder().build()
                .readTree(Files.readString(Path.of("src", "test", "resources", "play-bodies.example.json")))
                .forEach(examples::add);
            return examples;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Test
    void eachExampleIsWhatIsWritten() {
        assertThat(examples()).isNotEmpty().allSatisfy(example -> {
            MusicItem item = new MusicItem(MusicItem.Provider.of(example.path("provider").asString()).orElseThrow(),
                MusicItem.Type.of(example.path("type").asString()).orElseThrow(), example.path("id").asString());
            Boolean shuffle = example.path("shuffle").isBoolean() ? example.path("shuffle").asBoolean() : null;

            assertThat(PlayBody.of(item, example.path("name").asString(), shuffle))
                .isEqualTo(example.path("play").asString());
        });
    }

    @Test
    void everyEntryOfTheExampleListHasItsExample() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(Path.of("..", "music.example.yaml")));
        Properties list = yaml.getObject();
        List<String> entries = list.stringPropertyNames().stream().filter(name -> name.endsWith(".name"))
            .map(name -> name.split("\\.")[1]).toList();

        assertThat(entries).hasSizeGreaterThanOrEqualTo(3).allSatisfy(entry ->
            assertThat(examples()).anyMatch(example -> example.path("key").asString().equals(entry)
                && example.path("name").asString().equals(list.getProperty("entries." + entry + ".name"))));
    }
}
