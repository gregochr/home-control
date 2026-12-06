package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.content;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.io.ByteArrayInputStream;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.atomic.AtomicReference;

import jakarta.servlet.ReadListener;
import jakarta.servlet.ServletInputStream;
import jakarta.servlet.http.HttpServletRequest;

import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.problem.BodyLimitExceededException;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.http.MediaType;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;
import tools.jackson.databind.json.JsonMapper;

/** The 16 KB body limit, declared by Content-Length and counted as read. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class, webEnvironment = SpringBootTest.WebEnvironment.RANDOM_PORT)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class BodyLimitTest {

    private static final String TYPE = "urn:home-control:problem:payload-too-large";

    @Autowired
    private MockMvc mvc;

    @LocalServerPort
    private int port;

    private static String json(int bytes) {
        String prefix = "{\"step\":5,\"pad\":\"";
        String suffix = "\"}";
        return prefix + "x".repeat(bytes - prefix.length() - suffix.length()) + suffix;
    }

    @Test
    void aBodyOfExactlyTheLimitIsAccepted() throws Exception {
        String body = json(16384);
        assertThat(body.getBytes(StandardCharsets.UTF_8)).hasSize(16384);
        mvc.perform(post("/v1/lamps/desk/brighten").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isAccepted());
    }

    @Test
    void aDeclaredLengthOneOverIs413WithoutReadingTheBody() throws Exception {
        String body = json(16385);
        mvc.perform(post("/v1/lamps/desk/brighten").contentType(MediaType.APPLICATION_JSON).content(body))
            .andExpect(status().isPayloadTooLarge())
            .andExpect(content().contentTypeCompatibleWith("application/problem+json"))
            .andExpect(jsonPath("$.type").value(TYPE))
            .andExpect(jsonPath("$.status").value(413));
    }

    @Test
    void aChunkedBodyOverTheLimitIs413FromTheRealServer() throws Exception {
        HttpResponse<String> response = send(json(20000).getBytes(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.headers().firstValue("Content-Type")).hasValueSatisfying(
            type -> assertThat(type).startsWith("application/problem+json"));
        assertThat(response.body()).contains(TYPE);
    }

    @Test
    void aChunkedBodyUnderTheLimitIsAccepted() throws Exception {
        HttpResponse<String> response = send(json(2000).getBytes(StandardCharsets.UTF_8));
        assertThat(response.statusCode()).isEqualTo(202);
    }

    @Test
    void aChunkedTextBodyOverTheLimitIs413() throws Exception {
        byte[] body = "y".repeat(20000).getBytes(StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/probe/echo"))
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build();
        HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(413);
        assertThat(response.body()).contains(TYPE);
    }

    @Test
    void aChunkedTextBodyUnderTheLimitIsReadWhole() throws Exception {
        byte[] body = "y".repeat(3000).getBytes(StandardCharsets.UTF_8);
        HttpRequest request = HttpRequest.newBuilder(URI.create("http://127.0.0.1:" + port + "/v1/probe/echo"))
            .header("Content-Type", "text/plain")
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build();
        HttpResponse<String> response = client().send(request, HttpResponse.BodyHandlers.ofString());
        assertThat(response.statusCode()).isEqualTo(200);
        assertThat(response.body()).isEqualTo("{\"length\":3000}");
    }

    @Test
    void theWrappedRequestSharesOneCountingStreamAndReadsUtf8ByDefault() throws Exception {
        AtomicReference<HttpServletRequest> seen = new AtomicReference<>();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        request.setContent("héllo".getBytes(StandardCharsets.UTF_8));
        BodyLimitFilter filter = new BodyLimitFilter(writer());
        filter.doFilter(request, new MockHttpServletResponse(), (req, res) -> seen.set((HttpServletRequest) req));
        ServletInputStream first = seen.get().getInputStream();
        assertThat(seen.get().getInputStream()).isSameAs(first);
        assertThat(seen.get().getReader().readLine()).isEqualTo("héllo");
    }

    @Test
    void theReaderHonoursTheDeclaredEncoding() throws Exception {
        AtomicReference<String> line = new AtomicReference<>();
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/x");
        request.setCharacterEncoding("ISO-8859-1");
        request.setContent(new byte[] {'h', (byte) 0xE9});
        new BodyLimitFilter(writer()).doFilter(
            request, new MockHttpServletResponse(), (req, res) -> {
                try {
                    line.set(((HttpServletRequest) req).getReader().readLine());
                } catch (IOException e) {
                    throw new IllegalStateException(e);
                }
            });
        assertThat(line.get()).isEqualTo("hé");
    }

    @Test
    void theCountingStreamFailsOnTheByteThatCrossesTheLimit() throws Exception {
        CountingServletInputStream stream = new CountingServletInputStream(
            new Fixed(new byte[] {1, 2, 3, 4, 5, 6}), 4);
        assertThat(stream.read()).isEqualTo(1);
        byte[] buffer = new byte[2];
        assertThat(stream.read(buffer, 0, 2)).isEqualTo(2);
        assertThat(stream.read()).isEqualTo(4);
        assertThatThrownBy(stream::read)
            .isInstanceOf(BodyLimitExceededException.class);
    }

    @Test
    void theCountingStreamFailsOnABulkReadOverTheLimitAndNotOnEndOfStream() throws Exception {
        CountingServletInputStream stream = new CountingServletInputStream(new Fixed(new byte[5]), 4);
        assertThatThrownBy(() -> stream.read(new byte[8], 0, 8))
            .isInstanceOf(BodyLimitExceededException.class);
        CountingServletInputStream empty = new CountingServletInputStream(new Fixed(new byte[0]), 4);
        assertThat(empty.read()).isEqualTo(-1);
        assertThat(empty.read(new byte[2], 0, 2)).isEqualTo(-1);
    }

    @Test
    void theCountingStreamDelegatesItsReadinessState() {
        Fixed fixed = new Fixed(new byte[1]);
        CountingServletInputStream stream = new CountingServletInputStream(fixed, 4);
        assertThat(stream.isReady()).isTrue();
        assertThat(stream.isFinished()).isFalse();
        stream.setReadListener(null);
        assertThat(fixed.listenerSet).isTrue();
    }

    private static ProblemWriter writer() {
        return new ProblemWriter(JsonMapper.builder().build());
    }

    private HttpClient client() {
        return HttpClient.newHttpClient();
    }

    private HttpResponse<String> send(byte[] body) throws Exception {
        URI uri = URI.create("http://127.0.0.1:" + port + "/v1/lamps/desk/brighten");
        HttpRequest request = HttpRequest.newBuilder(uri).header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofInputStream(() -> new ByteArrayInputStream(body))).build();
        return client().send(request, HttpResponse.BodyHandlers.ofString());
    }

    /** A servlet stream over fixed bytes. */
    private static final class Fixed extends ServletInputStream {

        private final ByteArrayInputStream in;
        private boolean listenerSet;

        Fixed(byte[] bytes) {
            this.in = new ByteArrayInputStream(bytes);
        }

        @Override
        public int read() {
            return in.read();
        }

        @Override
        public int read(byte[] buffer, int offset, int length) {
            return in.read(buffer, offset, length);
        }

        @Override
        public boolean isFinished() {
            return in.available() == 0;
        }

        @Override
        public boolean isReady() {
            return true;
        }

        @Override
        public void setReadListener(ReadListener readListener) {
            listenerSet = true;
        }
    }
}
