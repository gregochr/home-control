package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.core.command.DeviceReports;
import org.gregochr.home.platform.web.fixture.LampController;
import org.gregochr.home.platform.web.fixture.LampReport;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** A report made through the platform's {@link DeviceReports} bean shows in {@code GET /v1/state}. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
// Asserts the exact state of the shared lamps: take a clean context, not one another class has reported to.
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class DeviceReportsStateTest {

    @Autowired
    private MockMvc mvc;

    @Autowired
    private DeviceReports reports;

    @Test
    void aReportThroughTheBeanIsServedWithItsFullState() throws Exception {
        reports.report(LampController.lamp("desk"), new LampReport(true, "on"));

        String body = mvc.perform(get("/v1/state")).andExpect(status().isOk())
            .andReturn().getResponse().getContentAsString();

        JsonMapper json = JsonMapper.builder().build();
        assertThat(json.readTree(body)).isEqualTo(json.readTree("""
            {"service":"lamp","resources":{
              "lamps/desk":{"reported":{"online":true,"power":"on"},"desired":null,"pendingCommandId":null,"ramp":null},
              "lamps/hall":{"reported":null,"desired":null,"pendingCommandId":null,"ramp":null}}}"""));
    }
}
