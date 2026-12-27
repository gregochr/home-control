package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.net.InetAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.time.Duration;

import org.apache.coyote.AbstractProtocol;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.bind.BoundAddressListener;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.core.env.Environment;
import org.springframework.test.context.ActiveProfiles;

/** The whole app on a real port: it loads, it listens on loopback only, and it exposes health and nothing else. */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.port=0")
@Import(StubSourceConfig.class)
class AdminApplicationTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ServletWebServerApplicationContext context;

    @Autowired
    private Environment environment;

    @Autowired
    private AdminSettings settings;

    private HttpResponse<String> get(String path) throws IOException, InterruptedException {
        try (HttpClient client = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
                .connectTimeout(TestPatience.NETWORK).build()) {
            HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + path))
                .timeout(Duration.ofSeconds(TestPatience.NETWORK_SECONDS)).GET().build();
            return client.send(request, HttpResponse.BodyHandlers.ofString());
        }
    }

    @Test
    void theContextLoadsWithTheDocumentedDefaults() {
        assertThat(settings.sonosUrl()).hasToString("http://127.0.0.1:8781");
        assertThat(settings.hueUrl()).hasToString("http://127.0.0.1:8782");
        assertThat(settings.deck()).contains(URI.create("http://127.0.0.1:8783"));
        assertThat(settings.refreshSeconds()).isEqualTo(15);
        assertThat(environment.getProperty("spring.application.name")).isEqualTo("admin-app");
        assertThat(environment.getProperty("server.request.header.forwarded.strategy")).isEqualTo("none");
    }

    @Test
    void theServerListensOnLoopbackOnly() {
        TomcatWebServer server = (TomcatWebServer) context.getWebServer();
        InetAddress bound = ((AbstractProtocol<?>) server.getTomcat().getConnector().getProtocolHandler())
            .getAddress();

        assertThat(bound).isNotNull();
        assertThat(bound.isLoopbackAddress()).isTrue();
        assertThat(environment.getProperty("server.address")).isEqualTo("127.0.0.1");
    }

    @Test
    void thePageIsServedOverARealConnectionWithItsHeaders() throws Exception {
        HttpResponse<String> response = get("/");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.headers().allValues("Content-Security-Policy")).hasSize(1);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
            type -> assertThat(type).startsWith("text/html"));
        assertThat(response.body()).contains("<h1>Devices</h1>");
    }

    @Test
    void theBoundAddressCheckIsInTheContext() {
        assertThat(context.getBeansOfType(BoundAddressListener.class)).hasSize(1);
    }

    @Test
    void healthIsUp() throws Exception {
        HttpResponse<String> response = get("/actuator/health");

        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).contains("\"status\":\"UP\"");
    }

    @Test
    void nothingElseOfActuatorIsThere() throws Exception {
        for (String path : new String[] {"/actuator/env", "/actuator/configprops", "/actuator/beans",
            "/actuator/mappings", "/actuator/info"}) {
            assertThat(get(path).statusCode()).as(path).isEqualTo(404);
        }
    }
}
