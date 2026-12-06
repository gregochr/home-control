package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.RawHttp;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Import;

/** The Host check against a real Tomcat, with the request shapes MockMvc cannot make. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@Import(ManualTime.class)
class HostRawSocketTest {

    private static final String FORBIDDEN = "urn:home-control:problem:forbidden-origin";

    @LocalServerPort
    private int port;

    private RawHttp.Response get(String requestLine, String hostHeader) throws Exception {
        String head = requestLine + "\r\n" + (hostHeader == null ? "" : "Host: " + hostHeader + "\r\n")
            + "Connection: close\r\n";
        return RawHttp.send(port, head, new byte[0]);
    }

    @Test
    void anAbsoluteFormLineNamingAnotherHostWithAnAllowedHostHeaderIsNeverServed() throws Exception {
        RawHttp.Response response = get("GET http://evil.example/v1/state HTTP/1.1", "127.0.0.1:" + port);
        // Tomcat itself may refuse the mismatch with a 400 before our filter sees it; either way it is not served.
        assertThat(response.status()).isIn(400, 403);
        assertThat(response.text()).doesNotContain("\"service\":\"lamp\"");
    }

    @Test
    void anAbsoluteFormLineAndAHostHeaderThatAreBothNotAllowedAreForbidden() throws Exception {
        RawHttp.Response response = get("GET http://evil.example/v1/state HTTP/1.1", "evil.example");
        assertThat(response.status()).isEqualTo(403);
        assertThat(response.text()).contains(FORBIDDEN);
    }

    @Test
    void anAbsoluteFormLineWithAllowedHostsAllRoundIsServed() throws Exception {
        RawHttp.Response response = get("GET http://127.0.0.1:" + port + "/v1/state HTTP/1.1", "127.0.0.1:" + port);
        assertThat(response.status()).isEqualTo(200);
    }

    @Test
    void anAllowedAbsoluteFormLineWithABadHostHeaderIsNeverServed() throws Exception {
        RawHttp.Response response = get("GET http://127.0.0.1:" + port + "/v1/state HTTP/1.1", "evil.example");
        assertThat(response.status()).isIn(400, 403);
        assertThat(response.text()).doesNotContain("\"service\":\"lamp\"");
    }

    @Test
    void anHttp10RequestWithoutAHostIsJudgedOnTheServerNameAndServed() throws Exception {
        RawHttp.Response response = get("GET /v1/state HTTP/1.0", null);
        assertThat(response.status()).isEqualTo(200);
        assertThat(response.text()).contains("\"service\":\"lamp\"");
    }

    @Test
    void anUpperCaseIpv6LiteralIsServed() throws Exception {
        assertThat(get("GET /v1/state HTTP/1.1", "[FE80::1]:" + port).status()).isEqualTo(200);
        assertThat(get("GET /v1/state HTTP/1.1", "[::FFFF:7F00:1]").status()).isEqualTo(200);
    }

    @Test
    void aNameThatIsNotAllowedIsForbidden() throws Exception {
        assertThat(get("GET /v1/state HTTP/1.1", "evil.example:" + port).status()).isEqualTo(403);
    }
}
