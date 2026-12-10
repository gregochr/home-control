package org.gregochr.home.platform.web.filter;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.assertj.core.api.Assertions.tuple;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;

import jakarta.servlet.DispatcherType;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MockMvc;

/** The client label, the MDC, and the one log line per request. */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import(ManualTime.class)
class ClientIdFilterTest {

    private final Logger filterLog = (Logger) LoggerFactory.getLogger(ClientIdFilter.class);
    private final ListAppender<ILoggingEvent> appender = new ListAppender<>();

    @Autowired
    private MockMvc mvc;

    @BeforeEach
    void capture() {
        appender.start();
        filterLog.addAppender(appender);
        filterLog.setLevel(Level.INFO);
    }

    @AfterEach
    void release() {
        filterLog.detachAppender(appender);
        appender.stop();
    }

    @ParameterizedTest
    @CsvSource(value = {"desk_panel,desk_panel", "Bad Label!,invalid", "'',invalid"})
    void theLabelIsTheHeaderWhenItIsShapedLikeAKey(String header, String expected) throws Exception {
        mvc.perform(get("/v1/probe/mdc").header(ClientIdFilter.HEADER, header)).andExpect(status().isOk())
            .andExpect(jsonPath("$.client").value(expected));
    }

    @Test
    void aMissingHeaderIsUnknown() throws Exception {
        mvc.perform(get("/v1/probe/mdc")).andExpect(jsonPath("$.client").value("unknown"))
            .andExpect(jsonPath("$.remote").value("127.0.0.1"));
    }

    @Test
    void theMdcIsClearedWhenTheRequestEnds() throws Exception {
        mvc.perform(get("/v1/probe/mdc").header(ClientIdFilter.HEADER, "desk_panel")).andExpect(status().isOk());
        assertThat(MDC.get("client")).isNull();
        assertThat(MDC.get("remote")).isNull();
    }

    @Test
    void theLogLineHasTheMethodPathStatusClientAndRemoteAddress() throws Exception {
        mvc.perform(get("/v1/probe/mdc").header(ClientIdFilter.HEADER, "desk_panel")
            .with(request -> {
                request.setRemoteAddr("203.0.113.9");
                return request;
            })).andExpect(status().isOk());
        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.getFirst();
        assertThat(event.getFormattedMessage())
            .isEqualTo("GET /v1/probe/mdc 200 client=desk_panel remote=203.0.113.9 " + millisOf(event) + " ms");
        assertThat(event.getKeyValuePairs()).extracting(pair -> pair.key, pair -> pair.value)
            .contains(tuple("method", "GET"),
                tuple("path", "/v1/probe/mdc"),
                tuple("status", 200));
    }

    private static Object millisOf(ILoggingEvent event) {
        return event.getKeyValuePairs().stream().filter(pair -> pair.key.equals("durationMs")).findFirst()
            .orElseThrow().value;
    }

    @Test
    void aControlCharacterInThePathIsNotLoggedRaw() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/a\nb");
        new ClientIdFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> { });
        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.getFirst().getFormattedMessage()).doesNotContain("\n");
    }

    @Test
    void aChainThatThrowsLogsNothingUntilTheErrorDispatchAndTheFailureStillPropagates() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("PUT", "/v1/state");
        MockHttpServletResponse response = new MockHttpServletResponse();
        assertThatThrownBy(() -> new ClientIdFilter().doFilter(request, response, (req, res) -> {
            throw new IllegalStateException("boom");
        })).isInstanceOf(IllegalStateException.class).hasMessage("boom");
        assertThat(appender.list).isEmpty();
        assertThat(MDC.get("client")).isNull();

        request.setDispatcherType(DispatcherType.ERROR);
        MockHttpServletResponse errorResponse = new MockHttpServletResponse();
        new ClientIdFilter().doFilter(request, errorResponse, (req, res) -> errorResponse.setStatus(413));

        assertThat(appender.list).hasSize(1);
        ILoggingEvent event = appender.list.getFirst();
        assertThat(event.getFormattedMessage()).startsWith("PUT /v1/state 413 client=unknown");
        assertThat(event.getKeyValuePairs()).extracting(pair -> pair.key, pair -> pair.value)
            .contains(tuple("status", 413));
    }

    @Test
    void aRequestThatWasLoggedIsNotLoggedAgainByItsErrorDispatch() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("GET", "/v1/nowhere");
        MockHttpServletResponse response = new MockHttpServletResponse();
        new ClientIdFilter().doFilter(request, response, (req, res) -> response.setStatus(404));
        assertThat(appender.list).hasSize(1);

        request.setDispatcherType(DispatcherType.ERROR);
        new ClientIdFilter().doFilter(request, response, (req, res) -> { });

        assertThat(appender.list).hasSize(1);
        assertThat(appender.list.getFirst().getFormattedMessage()).startsWith("GET /v1/nowhere 404 client=unknown");
    }

    @Test
    void aRequestThatWentAsyncIsNotLoggedUntilItsDispatchFinishes() throws Exception {
        MockHttpServletRequest request = new MockHttpServletRequest("POST", "/v1/lamps/desk/on");
        request.setAsyncSupported(true);
        new ClientIdFilter().doFilter(request, new MockHttpServletResponse(),
            (req, res) -> request.startAsync());
        assertThat(appender.list).isEmpty();
        request.getAsyncContext().complete();
        request.setDispatcherType(DispatcherType.ASYNC);
        new ClientIdFilter().doFilter(request, new MockHttpServletResponse(), (req, res) -> { });
        assertThat(appender.list).hasSize(1);
    }

    @Test
    void theClientIsRecordedWithTheCommandAndCanBeListed() throws Exception {
        mvc.perform(post("/v1/lamps/desk/on").header(ClientIdFilter.HEADER, "hall_panel"))
            .andExpect(status().isAccepted());
        mvc.perform(post("/v1/lamps/hall/on").header(ClientIdFilter.HEADER, "desk_panel"))
            .andExpect(status().isAccepted());
        // The listing is fed as the workers record outcomes, so wait for the command to show up.
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .untilAsserted(() -> mvc.perform(get("/v1/commands").param("client", "hall_panel"))
                .andExpect(status().isOk()).andExpect(jsonPath("$.commands.length()").value(1))
                .andExpect(jsonPath("$.commands[0].clientId").value("hall_panel"))
                .andExpect(jsonPath("$.commands[0].resource").value("lamps/desk")));
    }

    @Test
    void theAccessorFallsBackToUnknownWhenTheFilterDidNotRun() {
        assertThat(ClientIdFilter.clientId(new MockHttpServletRequest())).isEqualTo("unknown");
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAttribute(ClientIdFilter.CLIENT_ATTRIBUTE, "desk_panel");
        assertThat(ClientIdFilter.clientId(request)).isEqualTo("desk_panel");
    }
}
