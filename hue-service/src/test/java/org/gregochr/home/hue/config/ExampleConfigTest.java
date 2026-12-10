package org.gregochr.home.hue.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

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
 * The {@code hue} section of the repository's {@code config.example.yaml}, bound strictly (a key no property takes
 * fails) through the real {@link HueProperties}, so an example with a wrong property name fails the build.
 */
class ExampleConfigTest {

    private static final Path EXAMPLE = Path.of("..", "config.example.yaml");

    @Test
    void theExampleHueSectionBindsStrictly() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(EXAMPLE));

        HueProperties properties = new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("hue",
            Bindable.of(HueProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();

        assertThat(properties.serverPort()).isEqualTo(8782);
        assertThat(properties.bridgeIp()).isEqualTo("192.0.2.10");
        assertThat(properties.appKeyFile()).isEqualTo(Path.of("/run/secrets/hue.app-key"));
        assertThat(properties.pins().rooms()).isEmpty();
        assertThat(properties.pins().lights()).isEmpty();
    }
}
