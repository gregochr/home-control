package org.gregochr.home.deck.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.hamcrest.Matchers.contains;
import static org.hamcrest.Matchers.everyItem;
import static org.hamcrest.Matchers.is;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.random.RandomGenerator;

import org.gregochr.home.deck.companion.Pusher;
import org.gregochr.home.deck.companion.PusherSettings;
import org.gregochr.home.deck.deck.DeckLayout;
import org.gregochr.home.deck.deck.VariableNames;
import org.gregochr.home.deck.testing.FakeCompanion;
import org.gregochr.home.deck.testing.Layouts;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.time.ClockWaiter;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.SpringBootConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.WebMvcTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;

/**
 * {@code GET /v1/variables}: names and statuses, never values, no caching, and the platform's Origin gate. The
 * pusher is real but never started, so a status is what {@code offer} left it: pending, never sent.
 */
@Tag("spring")
@ActiveProfiles("test")
@WebMvcTest(VariablesController.class)
@Import(VariablesController.class)
class VariablesControllerTest {

    /** The slice's configuration: the layout, and a pusher that has not been started. */
    @SpringBootConfiguration
    static class Config {

        @Bean
        DeckLayout layout() {
            return Layouts.sample();
        }

        @Bean
        Pusher pusher(DeckLayout layout) {
            return new Pusher(new HashSet<>(VariableNames.all(layout)), new FakeCompanion(),
                PusherSettings.defaults(layout.resyncPeriod()), new Pusher.Environment(System::nanoTime,
                    new ClockWaiter(), RandomGenerator.getDefault(), new ManualScheduler(),
                    new LivenessRegistry()));
        }
    }

    @Autowired
    private MockMvc mvc;

    @Autowired
    private Pusher pusher;

    @Autowired
    private DeckLayout layout;

    @Test
    void everyVariableOfTheLayoutIsListedSortedWithItsStatus() throws Exception {
        MvcResult result = mvc.perform(get("/v1/variables")).andExpect(status().isOk())
            .andExpect(content().contentTypeCompatibleWith("application/json"))
            .andExpect(jsonPath("$.variables.length()").value(VariableNames.all(layout).size()))
            .andExpect(jsonPath("$.variables[0].name").value("deck_last_error"))
            .andExpect(jsonPath("$.variables[0].status").value("unpushed")).andReturn();

        List<String> names = VariableNames.all(layout).stream().sorted().toList();
        for (int index = 0; index < names.size(); index++) {
            assertThat(result.getResponse().getContentAsString()).contains("\"name\":\"" + names.get(index) + "\"");
        }
    }

    @Test
    void theListIsNeverCached() throws Exception {
        mvc.perform(get("/v1/variables")).andExpect(header().string("Cache-Control", "no-store"));
    }

    @Test
    void aVariableOfferedAndNotYetSentIsPendingAndItsValueIsNeverShown() throws Exception {
        pusher.offer(Map.of("hue_link", "a very particular value 8472"));

        MvcResult result = mvc.perform(get("/v1/variables")).andExpect(status().isOk())
            .andExpect(jsonPath("$.variables[?(@.name == 'hue_link')].status").value(contains("pending"))).andReturn();

        assertThat(result.getResponse().getContentAsString()).doesNotContain("8472").doesNotContain("particular");
    }

    @Test
    void everyEntryHasOnlyANameAndAStatus() throws Exception {
        mvc.perform(get("/v1/variables")).andExpect(jsonPath("$.variables[*].length()").value(
            everyItem(is(2))));
    }

    @Test
    void aRequestWithAnOriginIsRefusedWhateverTheOrigin() throws Exception {
        mvc.perform(get("/v1/variables").header("Origin", "http://127.0.0.1:8783"))
            .andExpect(status().isForbidden())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"));
    }

    @Test
    void onlyGetIsServed() throws Exception {
        mvc.perform(post("/v1/variables")).andExpect(status().isMethodNotAllowed());
    }
}
