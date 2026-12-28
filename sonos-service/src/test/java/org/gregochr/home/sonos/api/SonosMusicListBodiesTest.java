package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.nio.file.Path;
import java.util.List;
import java.util.Properties;
import java.util.stream.Collectors;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.media.ShareLink;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.config.YamlPropertiesFactoryBean;
import org.springframework.core.io.FileSystemResource;

/**
 * Every entry of {@code music.example.yaml}, sent as the deck sends it (docs/STEP-12B.md section 5), is accepted by the
 * item endpoint.
 */
class SonosMusicListBodiesTest extends SonosApiTestBase {

    private static final String ENTRIES = "entries.";

    private static Properties example() {
        YamlPropertiesFactoryBean yaml = new YamlPropertiesFactoryBean();
        yaml.setResources(new FileSystemResource(Path.of("..", "music.example.yaml")));
        return yaml.getObject();
    }

    /** The item of an entry, from its {@code item} or from its share link, which the music service turns into one. */
    private static MusicItem item(Properties list, String entry) {
        String link = list.getProperty(entry + ".link");
        if (link != null) {
            return ShareLink.parse(link).flatMap(ShareLink::item).orElseThrow();
        }
        String provider = list.getProperty(entry + ".item.provider");
        String type = list.getProperty(entry + ".item.type");
        return new MusicItem(MusicItem.Provider.of(provider).orElseThrow(), MusicItem.Type.of(type).orElseThrow(),
            String.valueOf(list.get(entry + ".item.id")));
    }

    @Test
    void theBodyTheDeckSendsForEachEntryIs202() throws Exception {
        Properties list = example();
        List<String> entries = list.stringPropertyNames().stream().filter(name -> name.startsWith(ENTRIES))
            .map(name -> name.substring(0, name.indexOf('.', ENTRIES.length()))).distinct().sorted()
            .collect(Collectors.toList());
        assertThat(entries).hasSizeGreaterThanOrEqualTo(3);

        for (String entry : entries) {
            MusicItem item = item(list, entry);
            Object shuffle = list.get(entry + ".shuffle");
            String body = "{\"item\":{\"provider\":\"" + item.provider().label() + "\",\"type\":\""
                + item.type().label() + "\",\"id\":\"" + item.id() + "\"}"
                // As the deck writes it: every name of the example list is one it passes on.
                + ",\"title\":\"" + list.getProperty(entry + ".name") + "\""
                + (shuffle == null ? "" : ",\"shuffle\":" + shuffle) + ",\"volume\":15}";
            mvc.perform(json(post("/v1/rooms/room_1/item"), body)).andExpect(status().isAccepted());
        }
    }
}
