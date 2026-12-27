package org.gregochr.home.music.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.nio.file.Path;
import java.util.List;

import org.gregochr.home.music.library.ListFile;
import org.gregochr.home.music.library.StubNames;
import org.gregochr.home.music.library.LibraryService;
import org.gregochr.home.music.provider.AppleMusicProvider;
import org.gregochr.home.music.provider.GlobalPlayerProvider;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.junit.jupiter.api.Test;
import org.springframework.boot.context.properties.bind.BindHandler;
import org.springframework.boot.context.properties.bind.Bindable;
import org.springframework.boot.context.properties.bind.Binder;
import org.springframework.boot.context.properties.bind.handler.NoUnboundElementsBindHandler;
import org.springframework.boot.context.properties.source.ConfigurationPropertySources;
import org.springframework.boot.env.YamlPropertySourceLoader;
import org.springframework.core.env.PropertySource;
import org.springframework.core.io.FileSystemResource;

/** The {@code music} section of {@code config.example.yaml} and the {@code music.example.yaml} list. */
class ExampleConfigTest {

    @Test
    void theExampleMusicSectionBindsStrictly() throws IOException {
        List<PropertySource<?>> sources = new YamlPropertySourceLoader().load("example",
            new FileSystemResource(Path.of("..", "config.example.yaml")));

        MusicProperties properties = new Binder(ConfigurationPropertySources.from(sources.getFirst())).bind("music",
            Bindable.of(MusicProperties.class), new NoUnboundElementsBindHandler(BindHandler.DEFAULT)).get();

        assertThat(properties.serverPort()).isEqualTo(8785);
        assertThat(properties.file()).isEqualTo(Path.of("/music/music.yaml"));
        assertThat(properties.country()).isEqualTo("gb");
    }

    @Test
    void theExampleListHasNoMistake() {
        Object[] state = new Object[1];
        LibraryService service = new LibraryService(List.of(new AppleMusicProvider(false), new GlobalPlayerProvider()),
            new DeviceReports() {
                @Override
                public void register(ResourceId resource) {
                    // nothing to keep
                }

                @Override
                public void report(ResourceId resource, ReportsOnline reported) {
                    if ("library/home".equals(resource.path())) {
                        state[0] = reported;
                    }
                }

                @Override
                public void occurrence(ResourceId resource, Object data) {
                    // nothing to keep
                }
            }, new StubNames());

        service.accept(new ListFile(Path.of("..", "music.example.yaml")).get());

        assertThat(state[0]).hasFieldOrPropertyWithValue("list", "ok").hasFieldOrPropertyWithValue("entries", 3);
    }
}
