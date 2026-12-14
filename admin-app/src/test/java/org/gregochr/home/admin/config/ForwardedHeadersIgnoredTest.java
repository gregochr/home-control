package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import jakarta.servlet.http.HttpServletRequest;

import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;

/**
 * The app never trusts {@code X-Forwarded-*} or {@code Forwarded} (STEP-8, behind {@code tailscale serve}): real
 * requests that carry every such header reach a probe in the test sources, which reports what the servlet request
 * says. The remote address, scheme, host and port must be the connection's own.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.port=0")
@Import({StubSourceConfig.class, ForwardedHeadersIgnoredTest.Probe.class})
class ForwardedHeadersIgnoredTest {

    @LocalServerPort
    private int port;

    /** Reports the connection as the servlet request sees it. */
    @RestController
    static class ProbeController {

        @GetMapping("/test-probe/connection")
        String connection(HttpServletRequest request) {
            return String.join("|", request.getRemoteAddr(), request.getScheme(), request.getServerName(),
                String.valueOf(request.getServerPort()), String.valueOf(request.isSecure()));
        }
    }

    /** Registers the probe for this test only. */
    @TestConfiguration
    static class Probe {

        @Bean
        ProbeController probeController() {
            return new ProbeController();
        }
    }

    private String connectionSeenWith(String... headers) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TestPatience.NETWORK).build()) {
            HttpRequest.Builder request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port
                + "/test-probe/connection")).timeout(Duration.ofSeconds(TestPatience.NETWORK_SECONDS)).GET();
            if (headers.length > 0) {
                request.headers(headers);
            }
            HttpResponse<String> response = client.send(request.build(), HttpResponse.BodyHandlers.ofString());
            assertThat(response.statusCode()).isEqualTo(200);
            return response.body();
        }
    }

    @Test
    void forwardedHeadersChangeNothingTheRequestSeesOfItsConnection() throws Exception {
        String own = "127.0.0.1|http|127.0.0.1|" + port + "|false";
        assertThat(connectionSeenWith()).as("the probe, with no forwarding headers").isEqualTo(own);

        String forwarded = connectionSeenWith(
            "X-Forwarded-For", "203.0.113.9",
            "X-Forwarded-Proto", "https",
            "X-Forwarded-Host", "evil.example",
            "X-Forwarded-Port", "8443",
            "Forwarded", "for=203.0.113.9;proto=https;host=evil.example:8443");

        assertThat(forwarded).as("remote address, scheme, host, port and secure flag, as the connection has them")
            .isEqualTo(own);
    }
}
