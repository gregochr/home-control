package org.gregochr.home.thermostat.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.put;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.thermostat.config.ThermostatServiceApplication;
import org.gregochr.home.thermostat.device.SimulatedThermostat;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * The whole service with its real executor and the simulated device. The simulation's own tick is an hour, so the
 * test moves it by hand and nothing here depends on the schedule.
 */
@Tag("spring")
@SpringBootTest(classes = ThermostatServiceApplication.class, properties = {"thermostat.tick=1h",
    "thermostat.zones.hall.temperature-c=18", "thermostat.zones.hall.setpoint-c=19",
    "thermostat.zones.lounge.temperature-c=20", "thermostat.zones.lounge.setpoint-c=20"})
@AutoConfigureMockMvc
@ActiveProfiles("test")
@DirtiesContext(classMode = DirtiesContext.ClassMode.AFTER_CLASS)
class ThermostatApiTest {

    private static final String PROBLEM = "urn:home-control:problem:";
    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    @Autowired
    private MockMvc mvc;

    @Autowired
    private SimulatedThermostat device;

    @AfterEach
    void deviceIsBackOnline() {
        device.online(true);
    }

    private MockHttpServletResponse sendAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder.header("Prefer", "wait=10")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    private JsonNode resource(String path) throws Exception {
        String body = mvc.perform(get("/v1/state")).andExpect(status().isOk()).andReturn().getResponse()
            .getContentAsString();
        return MAPPER.readTree(body).path("resources").path(path).path("reported");
    }

    private static JsonNode body(MvcResult result) throws Exception {
        return MAPPER.readTree(result.getResponse().getContentAsString());
    }

    @Test
    void aSetpointCommandRunsAndShowsInTheReportedState() throws Exception {
        MockHttpServletResponse response = sendAndWait(put("/v1/zones/hall/setpoint")
            .contentType("application/json").content("{\"setpointC\":21.5}"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(response.getContentAsString()).contains("\"succeeded\"");
        assertThat(resource("zones/hall").path("setpointC").asDouble()).isEqualTo(21.5);
        assertThat(resource("zones/lounge").path("temperatureC").isNumber()).isTrue();
        assertThat(resource("schedules/hall").path("entries")).hasSize(2);
    }

    @Test
    void aBoostIsAcceptedAndTheDeviceCountsItDown() throws Exception {
        MockHttpServletResponse response = sendAndWait(post("/v1/zones/lounge/boost"));
        assertThat(response.getStatus()).isEqualTo(200);
        assertThat(resource("zones/lounge").path("setpointC").asDouble()).isEqualTo(22.0);
        assertThat(resource("zones/lounge").path("boostRemainingSeconds").isNumber()).isTrue();
    }

    @Test
    void aModeCommandRunsAndADeviceReportReachesTheState() throws Exception {
        MockHttpServletResponse response = sendAndWait(put("/v1/zones/hall/mode")
            .contentType("application/json").content("{\"mode\":\"off\"}"));
        assertThat(response.getStatus()).isEqualTo(200);
        device.tick();
        assertThat(resource("zones/hall").path("mode").asString()).isEqualTo("OFF");
        assertThat(resource("zones/hall").path("heating").asBoolean(true)).isFalse();
    }

    @Test
    void theCatalogueListsTheZones() throws Exception {
        JsonNode catalogue = body(mvc.perform(get("/v1/catalogue")).andExpect(status().isOk()).andReturn());
        assertThat(catalogue.path("zones").get(0).asString()).isEqualTo("hall");
        assertThat(catalogue.path("zones").get(1).asString()).isEqualTo("lounge");
        assertThat(catalogue.path("schedules")).hasSize(2);
    }

    @Test
    void anUnknownZoneIsA404ProblemAndABadBodyA400() throws Exception {
        MvcResult missing = mvc.perform(post("/v1/zones/attic/boost")).andExpect(status().isNotFound())
            .andExpect(content().contentType("application/problem+json")).andReturn();
        assertThat(body(missing).path("type").asString()).isEqualTo(PROBLEM + "unknown-resource");
        MvcResult bad = mvc.perform(put("/v1/zones/hall/setpoint").contentType("application/json")
            .content("{\"setpointC\":99}")).andExpect(status().isBadRequest()).andReturn();
        assertThat(body(bad).path("detail").asString()).contains("setpointC");
    }

    @Test
    void anOfflineDeviceIsA503ForCommandsAndTheCatalogue() throws Exception {
        device.online(false);
        MvcResult refused = mvc.perform(post("/v1/zones/hall/boost")).andExpect(status().isServiceUnavailable())
            .andReturn();
        assertThat(body(refused).path("type").asString()).isEqualTo(PROBLEM + "device-offline");
        mvc.perform(get("/v1/catalogue")).andExpect(status().isServiceUnavailable());
    }

    @Test
    void onlyHealthIsExposedByTheActuator() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk());
        mvc.perform(get("/actuator/env")).andExpect(status().isNotFound());
        mvc.perform(get("/actuator/configprops")).andExpect(status().isNotFound());
    }
}
