package org.gregochr.home.platform.web.filter;

import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.web.servlet.MockMvc;

/** The Host gate, with {@code home.allowed-hosts} set to one name. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, properties = "home.allowed-hosts=Lounge.Example.ts.net")
@AutoConfigureMockMvc
@Import(ManualTime.class)
class HostCheckTest {

    @Autowired
    private MockMvc mvc;

    @ParameterizedTest
    @ValueSource(strings = {"192.168.1.5", "192.168.1.5:8782", "10.0.0.1:1", "localhost", "LOCALHOST:8781",
        "[::1]", "[::1]:8781", "[fe80::1]:8782", "lounge.example.ts.net", "lounge.example.ts.net:8782",
        "localhost.", "LOCALHOST.:8781", "lounge.example.ts.net.", "Lounge.Example.ts.net.:8782"})
    void acceptableHostsAreServed(String host) throws Exception {
        mvc.perform(get("/v1/state").header("Host", host)).andExpect(status().isOk());
    }

    @ParameterizedTest
    @ValueSource(strings = {"evil.example", "evil.example:8782", "192.168.1.5.evil.example", "256.1.1.1",
        "1.2.3", "1.2.3.4.5", "1.2.3.a", "::1", "[::1", "[]", "[not-ipv6]", "[::1]x", "[::1]:", "[::1]:abc",
        "192.168.1.5:", "192.168.1.5:80a", "192.168.1.5:123456", "[1:2]", "[1:2:3]", "[1:2:3:4:5:6:7:8:9]",
        "[evil.example:80]", "[a:b:c:d:e:f:g:h]", "localhost.evil.example", "a:b:c",
        "localhost..", ".", "lounge.example.ts.net..", "[::1].", "evil.example."})
    void otherHostsAreForbidden(String host) throws Exception {
        mvc.perform(get("/v1/state").header("Host", host)).andExpect(status().isForbidden())
            .andExpect(jsonPath("$.type").value("urn:home-control:problem:forbidden-origin"));
    }

    @Test
    void anEmptyHostIsForbidden() throws Exception {
        mvc.perform(get("/v1/state").header("Host", " ")).andExpect(status().isForbidden());
    }

    @Test
    void healthIsServedForAnyHost() throws Exception {
        mvc.perform(get("/actuator/health").header("Host", "evil.example")).andExpect(status().isOk());
    }

    @Test
    void withoutAHostHeaderTheServerNameIsChecked() throws Exception {
        mvc.perform(get("/v1/state").with(request -> {
            request.setServerName("evil.example");
            return request;
        })).andExpect(status().isForbidden());
        mvc.perform(get("/v1/state").with(request -> {
            request.setServerName("10.1.2.3");
            return request;
        })).andExpect(status().isOk());
    }
}
