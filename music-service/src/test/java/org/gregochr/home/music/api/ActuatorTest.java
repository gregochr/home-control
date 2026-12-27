package org.gregochr.home.music.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.file.Files;
import java.nio.file.Path;
import java.time.Duration;
import java.util.Map;

import org.gregochr.home.music.config.ManualTime;
import org.gregochr.home.music.config.MusicServiceApplication;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.context.DynamicPropertyRegistry;
import org.springframework.test.context.DynamicPropertySource;
import org.springframework.test.web.servlet.MockMvc;

import com.jayway.jsonpath.JsonPath;

/** The actuator exposes health and nothing else, and a wrong list file never makes it anything but up. */
@Tag("spring")
@SpringBootTest(classes = MusicServiceApplication.class)
@AutoConfigureMockMvc
@ActiveProfiles("test")
@Import(ManualTime.class)
class ActuatorTest {

    private static final Path FILE = wrongFile();

    @DynamicPropertySource
    static void properties(DynamicPropertyRegistry registry) {
        registry.add("music.file", FILE::toString);
    }

    private static Path wrongFile() {
        try {
            Path file = Files.createTempFile("music", ".yaml");
            file.toFile().deleteOnExit();
            return Files.writeString(file, "entries: {");
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private ManualScheduler scheduler;

    private String body(String path) throws Exception {
        return mvc.perform(get(path)).andExpect(status().isOk()).andReturn().getResponse().getContentAsString();
    }

    @Test
    void healthIsUpWithAWrongFile() throws Exception {
        scheduler.advance(Duration.ofMinutes(10));

        String list = JsonPath.read(body("/v1/state"), "$.resources['library/home'].reported.list");
        String health = JsonPath.read(body("/actuator/health"), "$.status");

        assertThat(list).isEqualTo("incomplete");
        assertThat(health).isEqualTo("UP");
    }

    @ParameterizedTest
    @ValueSource(strings = {"/actuator/env", "/actuator/configprops", "/actuator/beans", "/actuator/mappings",
        "/actuator/info", "/actuator/loggers", "/actuator/heapdump", "/actuator/threaddump"})
    void nothingElseIsExposed(String path) throws Exception {
        mvc.perform(get(path)).andExpect(status().isNotFound());
    }

    @Test
    void theIndexListsOnlyHealth() throws Exception {
        Map<String, Object> links = JsonPath.read(body("/actuator"), "$._links");

        assertThat(links).containsKey("health").doesNotContainKeys("env", "configprops", "beans");
    }
}
