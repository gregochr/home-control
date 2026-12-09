package org.gregochr.home.platform.web.health;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.util.Map;

import org.gregochr.home.platform.web.spi.DeviceStatusProvider;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** The {@code devices} component stays UP while it reports an offline device, so a restart is never asked for. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, properties = "management.endpoint.health.show-details=always")
@AutoConfigureMockMvc
@Import({ManualTime.class, DeviceHealthTest.OfflineLamp.class})
class DeviceHealthTest {

    /** A provider whose only device is offline. */
    @TestConfiguration(proxyBeanMethods = false)
    static class OfflineLamp {

        @Bean
        DeviceStatusProvider deviceStatusProvider() {
            return () -> Map.of("lamp", "offline");
        }
    }

    @Autowired
    private MockMvc mvc;

    @Test
    void anOfflineDeviceIsReportedInDetailAndHealthStaysUp() throws Exception {
        mvc.perform(get("/actuator/health")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("UP"))
            .andExpect(jsonPath("$.components.devices.status").value("UP"))
            .andExpect(jsonPath("$.components.devices.details.lamp").value("offline"));
    }
}
