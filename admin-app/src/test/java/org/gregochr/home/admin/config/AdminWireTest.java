package org.gregochr.home.admin.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.InetAddress;
import java.net.Socket;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.apache.catalina.Container;
import org.apache.catalina.core.StandardContext;
import org.apache.tomcat.util.descriptor.web.FilterMap;
import org.gregochr.home.admin.testing.StubSourceConfig;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.tomcat.TomcatWebServer;
import org.springframework.boot.web.server.servlet.context.ServletWebServerApplicationContext;
import org.springframework.context.annotation.Import;
import org.springframework.test.context.ActiveProfiles;

/**
 * The answers on a real socket: every kind of answer carries exactly one policy and one cache rule, and the filter
 * chain is the one the app is built to have.
 */
@Tag("spring")
@ActiveProfiles("test")
@SpringBootTest(webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT, properties = "server.port=0")
@Import(StubSourceConfig.class)
class AdminWireTest {

    @LocalServerPort
    private int port;

    @Autowired
    private ServletWebServerApplicationContext context;

    /** One answer as read off the socket: the status and the headers by name, each with all its values. */
    private record Raw(int status, Map<String, List<String>> headers) {
    }

    private Raw raw(String method, String path, String extraHeaders) throws IOException {
        try (Socket socket = new Socket(InetAddress.getLoopbackAddress(), port)) {
            socket.setSoTimeout((int) TestPatience.NETWORK.toMillis());
            String head = method + " " + path + " HTTP/1.1\r\nHost: 127.0.0.1:" + port + "\r\n" + extraHeaders
                + "Content-Length: 0\r\nConnection: close\r\n\r\n";
            socket.getOutputStream().write(head.getBytes(StandardCharsets.US_ASCII));
            socket.getOutputStream().flush();
            BufferedReader in = new BufferedReader(new InputStreamReader(socket.getInputStream(),
                StandardCharsets.ISO_8859_1));
            int status = Integer.parseInt(in.readLine().split(" ")[1]);
            Map<String, List<String>> headers = new TreeMap<>(String.CASE_INSENSITIVE_ORDER);
            for (String line = in.readLine(); line != null && !line.isEmpty(); line = in.readLine()) {
                int colon = line.indexOf(':');
                headers.computeIfAbsent(line.substring(0, colon), key -> new ArrayList<>())
                    .add(line.substring(colon + 1).trim());
            }
            return new Raw(status, headers);
        }
    }

    @ParameterizedTest(name = "{0} {1} gives {2}")
    @CsvSource(delimiter = '|', textBlock = """
        GET  | /static/nothing.css | 404
        GET  | /nowhere            | 404
        POST | /                   | 405
        GET  | /                   | 200
        """)
    void everyKindOfAnswerCarriesExactlyOnePolicyAndOneCacheRule(String method, String path, int status)
            throws IOException {
        Raw answer = raw(method, path, "");

        assertThat(answer.status()).isEqualTo(status);
        assertThat(answer.headers().get("Content-Security-Policy")).hasSize(1);
        assertThat(answer.headers().get("Cache-Control")).containsExactly("no-store");
    }

    @Test
    void aReadWithAnOriginIsForbiddenWithOnePolicyAndOneCacheRule() throws IOException {
        Raw answer = raw("GET", "/", "Origin: http://evil.example\r\n");

        assertThat(answer.status()).isEqualTo(403);
        assertThat(answer.headers().get("Content-Security-Policy")).hasSize(1);
        assertThat(answer.headers().get("Cache-Control")).containsExactly("no-store");
    }

    @Test
    void anExistingStaticFileHasOneCacheRuleToo() throws IOException {
        Raw answer = raw("GET", "/static/admin.css", "");

        assertThat(answer.status()).isEqualTo(200);
        assertThat(answer.headers().get("Content-Security-Policy")).hasSize(1);
        assertThat(answer.headers().get("Cache-Control")).containsExactly("no-cache");
    }

    @Test
    void theChainIsHeadersAndEncodingThenObservationThenTheStartersFour() {
        TomcatWebServer server = (TomcatWebServer) context.getWebServer();
        List<String> names = new ArrayList<>();
        for (Container child : server.getTomcat().getHost().findChildren()) {
            StandardContext standard = (StandardContext) child;
            for (FilterMap map : standard.findFilterMaps()) {
                names.add(standard.findFilterDef(map.getFilterName()).getFilter().getClass().getSimpleName());
            }
        }

        assertThat(names).containsExactly("SecurityHeadersFilter", "OrderedCharacterEncodingFilter",
            "ServerHttpObservationFilter", "OriginRejectingFilter", "ClientIdFilter", "BodyLimitFilter",
            "EmptyBodyFilter", "OrderedFormContentFilter", "OrderedRequestContextFilter", "WsFilter");
    }
}
