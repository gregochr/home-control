package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.room.SonosSettings;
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
 * The {@code sonos} section of the repository's {@code config.example.yaml}, bound strictly (a key no property takes
 * fails) through the real {@link SonosProperties} and checked by the real {@link SonosSettings} rules, so an example
 * the service would refuse at start-up fails the build.
 */
class ExampleConfigTest {

    private static final Path EXAMPLE = Path.of("..", "config.example.yaml");

    @Test
    void theExampleSonosSectionBindsStrictlyAndPassesEverySettingsRule() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(EXAMPLE));

        SonosProperties properties = new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("sonos",
            Bindable.of(SonosProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();
        SonosSettings settings = properties.settings();

        assertThat(properties.serverPort()).isEqualTo(8781);
        assertThat(properties.eventPort()).isEqualTo(3400);
        assertThat(properties.ssdpPort()).isEqualTo(1905);
        assertThat(properties.seedIps()).isEmpty();
        assertThat(properties.favouritesRefresh()).isEqualTo(Duration.ofMinutes(10));
        assertThat(settings.defaultCoordinator().value()).isEqualTo("office");
    }
}
