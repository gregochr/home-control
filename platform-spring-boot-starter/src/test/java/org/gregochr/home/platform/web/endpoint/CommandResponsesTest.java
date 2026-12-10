package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.awaitility.Awaitility.await;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.header;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.jsonPath;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.request;
import static org.springframework.test.web.servlet.result.MockMvcResultMatchers.status;

import java.time.Duration;
import java.util.Map;

import com.jayway.jsonpath.JsonPath;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.web.fixture.FakeLampExecutor;
import org.gregochr.home.platform.web.fixture.LampTestApplication;
import org.gregochr.home.platform.web.fixture.ManualTime;
import org.gregochr.home.platform.web.fixture.SpareLamps;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.webmvc.test.autoconfigure.AutoConfigureMockMvc;
import org.springframework.context.annotation.Import;
import org.springframework.test.annotation.DirtiesContext;
import org.springframework.test.web.servlet.MockMvc;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.ResultActions;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * The shape of every command answer: the 202 with its real status, and each row of the {@code Prefer: wait} table.
 * Each test uses a lamp of its own, and the clock and scheduler are manual, so nothing here sleeps.
 */
@Tag("spring")
@SpringBootTest(classes = LampTestApplication.class)
@AutoConfigureMockMvc
@Import({ManualTime.class, SpareLamps.class})
@DirtiesContext(classMode = DirtiesContext.ClassMode.BEFORE_CLASS)
class CommandResponsesTest {

    private static final String PROBLEM_PREFIX = "urn:home-control:problem:";

    @Autowired
    private MockMvc mvc;

    @Autowired
    private FakeLampExecutor executor;

    @Autowired
    private ManualScheduler scheduler;

    @Autowired
    private CommandQueues queues;

    private FakeLampExecutor.Hold hold;

    @BeforeEach
    void reset() {
        executor.reset();
        hold = null;
    }

    @AfterEach
    void drain() {
        if (hold != null) {
            hold.release();
        }
        executor.reset();
        await().pollDelay(Duration.ZERO).pollInterval(Duration.ofMillis(5)).atMost(TestPatience.NETWORK)
            .untilAsserted(() -> assertThat(queues.outcomes().recent(null, null, 200))
                .noneMatch(listed -> listed.status().phase() != CommandStatus.Phase.FINAL));
    }

    private static String lamp(int number) {
        return SpareLamps.lamp(number);
    }

    /** Holds the lamp's command queue by running one command that waits at a gate. */
    private void holdHead(String lamp) throws Exception {
        hold = executor.hold();
        mvc.perform(post("/v1/lamps/" + lamp + "/on")).andExpect(status().isAccepted());
        assertThat(hold.awaitStarted()).isTrue();
    }

    private static String commandId(MvcResult result) throws Exception {
        return JsonPath.read(result.getResponse().getContentAsString(), "$.commandId");
    }

    /** Performs a request and, if it went async, completes it: what a real client sees. */
    private ResultActions settle(MockHttpServletRequestBuilder builder) throws Exception {
        ResultActions first = mvc.perform(builder);
        MvcResult result = first.andReturn();
        if (!result.getRequest().isAsyncStarted()) {
            return first;
        }
        result.getAsyncResult(10_000);
        return mvc.perform(asyncDispatch(result));
    }

    /** Starts a request that is expected to wait, and returns it still pending. */
    private MvcResult startWaiting(MockHttpServletRequestBuilder builder) throws Exception {
        return mvc.perform(builder).andExpect(request().asyncStarted()).andReturn();
    }

    private ResultActions finish(MvcResult pending) throws Exception {
        pending.getAsyncResult(10_000);
        return mvc.perform(asyncDispatch(pending));
    }

    @Test
    void aCommandBehindARunningOneIs202QueuedWithALocation() throws Exception {
        holdHead(lamp(1));
        MvcResult result = mvc.perform(post("/v1/lamps/" + lamp(1) + "/brighten")).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("queued")).andExpect(jsonPath("$.noop").doesNotExist())
            .andReturn();
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/v1/commands/" + commandId(result));
        assertThat(result.getResponse().getHeader("Preference-Applied")).isNull();
    }

    @Test
    void theHeadCommandIsReportedRunning() throws Exception {
        hold = executor.hold();
        MvcResult result = mvc.perform(post("/v1/lamps/" + lamp(2) + "/on")).andExpect(status().isAccepted())
            .andReturn();
        assertThat(hold.awaitStarted()).isTrue();
        mvc.perform(get("/v1/commands/" + commandId(result))).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("running")).andExpect(jsonPath("$.command").value("on"));
    }

    @Test
    void aToggleThatCancelsAQueuedToggleIsAlreadyANoop() throws Exception {
        holdHead(lamp(3));
        mvc.perform(post("/v1/lamps/" + lamp(3) + "/toggle")).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("queued"));
        mvc.perform(post("/v1/lamps/" + lamp(3) + "/toggle")).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("succeeded")).andExpect(jsonPath("$.noop").value(true));
    }

    @Test
    void aBodylessPostWithoutAContentTypeReachesTheHandler() throws Exception {
        mvc.perform(post("/v1/lamps/" + lamp(4) + "/toggle")).andExpect(status().isAccepted());
        mvc.perform(post("/v1/lamps/" + lamp(4) + "/brighten")).andExpect(status().isAccepted());
    }

    @Test
    void waitingForASuccessIs200WithPreferenceApplied() throws Exception {
        settle(post("/v1/lamps/" + lamp(5) + "/on").header("Prefer", "wait=5")).andExpect(status().isOk())
            .andExpect(header().string("Preference-Applied", "wait")).andExpect(jsonPath("$.status").value("succeeded"))
            .andExpect(jsonPath("$.command").value("on")).andExpect(jsonPath("$.commandId").exists());
    }

    @Test
    void waitingOnAQueuedCommandAnswersWhenItFinishes() throws Exception {
        holdHead(lamp(6));
        MvcResult pending = startWaiting(post("/v1/lamps/" + lamp(6) + "/brighten").header("Prefer", "wait=5"));
        hold.release();
        finish(pending).andExpect(status().isOk()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(jsonPath("$.status").value("succeeded"));
    }

    @Test
    void waitingForAFailureGivesItsProblemWithItsRetryAfter() throws Exception {
        executor.behave(command -> new Outcome.Failed(new Problem(ProblemType.RATE_LIMITED, "Slow down",
            "Too fast", Map.of("bridge", "one"))));
        settle(post("/v1/lamps/" + lamp(7) + "/on").header("Prefer", "wait=5"))
            .andExpect(status().isServiceUnavailable()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(header().string("Retry-After", "1"))
            .andExpect(jsonPath("$.type").value(PROBLEM_PREFIX + "rate-limited"))
            .andExpect(jsonPath("$.bridge").value("one"));
    }

    @Test
    void aDisabledApiFailureIs503WithAFiveSecondRetryAfter() throws Exception {
        executor.behave(command -> new Outcome.Failed(new Problem(ProblemType.API_DISABLED, "Off", "Off",
            Map.of())));
        settle(post("/v1/lamps/" + lamp(8) + "/on").header("Prefer", "wait=5"))
            .andExpect(status().isServiceUnavailable()).andExpect(header().string("Retry-After", "5"))
            .andExpect(jsonPath("$.type").value(PROBLEM_PREFIX + "api-disabled"));
    }

    @Test
    void aCommandDroppedAsStaleIs409Stale() throws Exception {
        holdHead(lamp(9));
        MvcResult pending = startWaiting(post("/v1/lamps/" + lamp(9) + "/brighten").header("Prefer", "wait=10"));
        scheduler.advance(Duration.ofSeconds(6));
        hold.release();
        finish(pending).andExpect(status().isConflict()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(jsonPath("$.type").value(PROBLEM_PREFIX + "stale"));
    }

    @Test
    void aSupersededCommandIs200WithTheSurvivorsFinalStatus() throws Exception {
        holdHead(lamp(10));
        MvcResult queued = mvc.perform(post("/v1/lamps/" + lamp(10) + "/on")).andExpect(status().isAccepted())
            .andReturn();
        MvcResult pending = startWaiting(get("/v1/commands/" + commandId(queued)).header("Prefer", "wait=5"));
        MvcResult survivor = mvc.perform(post("/v1/lamps/" + lamp(10) + "/on")).andReturn();
        hold.release();
        finish(pending).andExpect(status().isOk()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(jsonPath("$.status").value("superseded"))
            .andExpect(jsonPath("$.intoCommandId").value(commandId(survivor)))
            .andExpect(jsonPath("$.finalStatus").value("succeeded"));
    }

    @Test
    void aPostWaitingOnACommandThatIsSupersededIs200WithTheSurvivorsFinalStatus() throws Exception {
        holdHead(lamp(16));
        MvcResult pending = startWaiting(post("/v1/lamps/" + lamp(16) + "/on").header("Prefer", "wait=5"));
        MvcResult survivor = mvc.perform(post("/v1/lamps/" + lamp(16) + "/on")).andReturn();
        hold.release();
        finish(pending).andExpect(status().isOk()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(jsonPath("$.status").value("superseded"))
            .andExpect(jsonPath("$.intoCommandId").value(commandId(survivor)))
            .andExpect(jsonPath("$.finalStatus").value("succeeded"));
    }

    @Test
    void aGetThatWaitsLongerThanItsWaitIs202WithNoPreferenceApplied() throws Exception {
        holdHead(lamp(17));
        MvcResult queued = mvc.perform(post("/v1/lamps/" + lamp(17) + "/brighten")).andExpect(status().isAccepted())
            .andReturn();
        MvcResult pending = startWaiting(get("/v1/commands/" + commandId(queued)).header("Prefer", "wait=2"));
        scheduler.advance(Duration.ofSeconds(2));
        MvcResult result = finish(pending).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("queued")).andReturn();
        assertThat(result.getResponse().getHeader("Preference-Applied")).isNull();
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/v1/commands/" + commandId(queued));
    }

    @Test
    void aMergedCommandFollowsItsSurvivor() throws Exception {
        holdHead(lamp(11));
        MvcResult first = mvc.perform(post("/v1/lamps/" + lamp(11) + "/brighten")).andReturn();
        MvcResult pending = startWaiting(get("/v1/commands/" + commandId(first)).header("Prefer", "wait=5"));
        mvc.perform(post("/v1/lamps/" + lamp(11) + "/brighten")).andExpect(status().isAccepted());
        hold.release();
        finish(pending).andExpect(status().isOk()).andExpect(header().string("Preference-Applied", "wait"))
            .andExpect(jsonPath("$.status").value("succeeded"));
    }

    @Test
    void aWaitThatRunsOutIs202WithALocationAndNoPreferenceApplied() throws Exception {
        holdHead(lamp(12));
        MvcResult pending = startWaiting(post("/v1/lamps/" + lamp(12) + "/brighten").header("Prefer", "wait=2"));
        scheduler.advance(Duration.ofSeconds(2));
        MvcResult result = finish(pending).andExpect(status().isAccepted())
            .andExpect(jsonPath("$.status").value("queued")).andReturn();
        assertThat(result.getResponse().getHeader("Preference-Applied")).isNull();
        assertThat(result.getResponse().getHeader("Location")).isEqualTo("/v1/commands/" + commandId(result));
    }

    @Test
    void aWaitIsCappedAtTenSeconds() throws Exception {
        holdHead(lamp(13));
        MvcResult pending = startWaiting(post("/v1/lamps/" + lamp(13) + "/brighten").header("Prefer", "wait=60"));
        scheduler.advance(Duration.ofSeconds(9));
        assertThatThrownBy(() -> pending.getAsyncResult(100)).isInstanceOf(IllegalStateException.class);
        scheduler.advance(Duration.ofSeconds(1));
        finish(pending).andExpect(status().isAccepted()).andExpect(jsonPath("$.status").value("queued"));
    }

    @Test
    void anInvalidPreferValueIsIgnored() throws Exception {
        for (String prefer : new String[] {"wait=abc", "wait=-1", "wait=1.5", "wait=0", "wait", "respond-async"}) {
            MvcResult result = mvc.perform(post("/v1/lamps/" + lamp(14) + "/brighten").header("Prefer", prefer))
                .andExpect(status().isAccepted()).andReturn();
            assertThat(result.getRequest().isAsyncStarted()).as(prefer).isFalse();
            assertThat(result.getResponse().getHeader("Preference-Applied")).as(prefer).isNull();
        }
    }

    @Test
    void waitingOnAFinishedCommandAnswersAtOnceAndSaysSo() throws Exception {
        MvcResult done = mvc.perform(post("/v1/lamps/" + lamp(15) + "/on").header("Prefer", "wait=5"))
            .andReturn();
        String id = done.getRequest().isAsyncStarted() ? commandId(mvc.perform(asyncDispatch(done)).andReturn())
            : commandId(done);
        mvc.perform(get("/v1/commands/" + id).header("Prefer", "wait=5")).andExpect(status().isOk())
            .andExpect(jsonPath("$.status").value("succeeded"))
            .andExpect(header().string("Preference-Applied", "wait"));
    }
}
