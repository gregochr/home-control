package org.gregochr.home.platform.web.health;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.gregochr.home.platform.core.liveness.LivenessRegistry;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.ResultMatcher;

/** Health, liveness and the watchdog, driven by the manual scheduler. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class HealthTest {

    private static final Duration PERIOD = Duration.ofSeconds(5);

    private static final AtomicBoolean STUCK = new AtomicBoolean();
    private static final AtomicBoolean REGISTERED = new AtomicBoolean();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private LivenessRegistry registry;

    @Autowired
    private ManualScheduler scheduler;

    @BeforeEach
    void registerCheck() {
        if (REGISTERED.compareAndSet(false, true)) {
            registry.register("test-probe", () -> STUCK.get() ? Liveness.failing("the probe is stuck") : Liveness.OK);
        }
        ManualTime.HALTS.clear();
    }

    @AfterEach
    void recover() {
        STUCK.set(false);
        scheduler.advance(PERIOD);
    }

    @Test
    void healthIsUpWithNoDetails() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP")).andExpect(jsonPath("$.components").doesNotExist())
            .andExpect(jsonPath("$.groups[0]").value("liveness"))
            .andExpect(jsonPath("$.groups[1]").value("readiness"));
    }

    /** The body is exactly one field, {@code status}, with this value. */
    private static ResultMatcher statusOnly(String status) {
        return result -> assertThat(JsonPath.<Map<String, Object>>read(result.getResponse().getContentAsString(), "$"))
            .containsExactly(Map.entry("status", status));
    }

    @Test
    void theProbesAreUpWhenNothingIsWrong() throws Exception {
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
            .andExpect(statusOnly("UP"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk())
            .andExpect(statusOnly("UP"));
    }

    @Test
    void aFailingCheckTurnsLivenessDownAndRecoveryTurnsItUp() throws Exception {
        STUCK.set(true);
        scheduler.advance(PERIOD);
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isServiceUnavailable())
            .andExpect(statusOnly("DOWN"));
        mvc.perform(get("/actuator/health")).andExpect(status().isServiceUnavailable())
            .andExpect(jsonPath("$.status").value("DOWN"));
        mvc.perform(get("/actuator/health/readiness")).andExpect(status().isOk());

        STUCK.set(false);
        scheduler.advance(PERIOD);
        mvc.perform(get("/actuator/health/liveness")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"));
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
    }

    @Test
    void aCheckThatStaysFailingForAMinuteHaltsTheProcess() {
        STUCK.set(true);
        scheduler.advance(Duration.ofSeconds(60));
        assertThat(ManualTime.HALTS).isEmpty();
        scheduler.advance(PERIOD);
        assertThat(ManualTime.HALTS).containsExactly(1);
    }

    @Test
    void aCheckThatRecoversInTimeNeverHalts() {
        STUCK.set(true);
        scheduler.advance(Duration.ofSeconds(40));
        STUCK.set(false);
        scheduler.advance(Duration.ofSeconds(60));
        STUCK.set(true);
        scheduler.advance(Duration.ofSeconds(40));
        assertThat(ManualTime.HALTS).isEmpty();
    }

    @Test
    void onlyHealthIsExposedOverHttp() throws Exception {
        String body = mvc.perform(get("/actuator")).andExpect(status().isOk()).andReturn().getResponse()
            .getContentAsString();
        Set<String> links = Set.copyOf(JsonPath.<java.util.Map<String, Object>>read(body, "$._links").keySet());
        assertThat(links).containsExactlyInAnyOrder("self", "health", "health-path");
        mvc.perform(get("/actuator/info")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
    }
}
