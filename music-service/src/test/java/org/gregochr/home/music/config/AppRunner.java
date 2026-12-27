package org.gregochr.home.music.config;

import java.nio.file.Path;
import java.util.ArrayList;
import java.util.List;

import org.springframework.boot.WebApplicationType;
import org.springframework.boot.builder.SpringApplicationBuilder;

/** Starts the whole service outside a test context, on a random port and a manual clock. */
final class AppRunner {

    private AppRunner() {
    }

    static SpringApplicationBuilder builder(Path file, String... extra) {
        List<String> properties = new ArrayList<>(List.of("music.server-port=0", "music.file=" + file));
        properties.addAll(List.of(extra));
        return new SpringApplicationBuilder(MusicServiceApplication.class, ManualTime.class)
            .profiles("test").web(WebApplicationType.SERVLET).properties(properties.toArray(String[]::new));
    }
}
