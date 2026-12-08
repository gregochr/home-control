package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

import jakarta.servlet.AsyncEvent;
import jakarta.servlet.AsyncListener;

import org.gregochr.home.platform.core.codec.EventCodec;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.springframework.http.ResponseEntity;
import org.springframework.mock.web.MockAsyncContext;
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.web.context.request.async.DeferredResult;
import org.springframework.web.context.request.async.StandardServletAsyncWebRequest;
import org.springframework.web.context.request.async.WebAsyncManager;
import org.springframework.web.context.request.async.WebAsyncUtils;

/** The responder's paths that need a command to vanish or a wait to fail, which a real queue never does. */
@Tag("spring")
class CommandResponsesUnitTest {

    private static final CommandId ID = CommandId.parse("00000000-0000-0000-0000-000000000001").orElseThrow();

    private final CommandQueues queues = mock(CommandQueues.class);
    private final OutcomeStore outcomes = mock(OutcomeStore.class);
    private final CommandResponses responses = new CommandResponses(queues);

    private DeferredResult<?> startWait(CompletableFuture<CommandStatus> future) {
        return startWait(future, new MockHttpServletRequest());
    }

    private DeferredResult<?> startWait(CompletableFuture<CommandStatus> future, MockHttpServletRequest request) {
        when(queues.outcomes()).thenReturn(outcomes);
        when(outcomes.await(ID, Duration.ofSeconds(5))).thenReturn(future);
        request.addHeader("Prefer", "wait=5");
        return (DeferredResult<?>) responses.respond(request, ID);
    }

    private static void fireTimeout(MockHttpServletRequest request) throws Exception {
        MockAsyncContext context = (MockAsyncContext) request.getAsyncContext();
        for (AsyncListener listener : context.getListeners()) {
            listener.onTimeout(new AsyncEvent(context));
        }
    }

    @Test
    void acceptingACommandTheQueuesNeverHeardOfIsNotFound() {
        when(queues.status(ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> responses.accepted(ID)).isInstanceOfSatisfying(CommandRejectedException.class,
            rejected -> assertThat(rejected.problem().type()).isEqualTo(ProblemType.NOT_FOUND));
    }

    @Test
    void aWaitOnACommandThatVanishedIsAnsweredWithNotFoundAtShutdown() {
        DeferredResult<?> deferred = startWait(new CompletableFuture<>());
        assertThat(responses.pendingWaits()).isEqualTo(1);
        when(queues.status(ID)).thenReturn(Optional.empty());
        responses.completeAll();
        ResponseEntity<?> answer = (ResponseEntity<?>) deferred.getResult();
        assertThat(answer.getStatusCode().value()).isEqualTo(404);
        assertThat(((EventCodec.ProblemWire) answer.getBody()).title()).isEqualTo("Unknown command");
        assertThat(responses.pendingWaits()).isZero();
    }

    @Test
    void aWaitThatFailsForAnyOtherReasonIsAnInternalProblemWithoutTheMessage() {
        CompletableFuture<CommandStatus> future = new CompletableFuture<>();
        DeferredResult<?> deferred = startWait(future);
        future.completeExceptionally(new IllegalStateException("secret"));
        ResponseEntity<?> answer = (ResponseEntity<?>) deferred.getResult();
        assertThat(answer.getStatusCode().value()).isEqualTo(500);
        assertThat(((EventCodec.ProblemWire) answer.getBody()).detail()).doesNotContain("secret");
        assertThat(responses.pendingWaits()).isZero();
    }

    @Test
    void aWaitThatOutlivesItsDeferredResultIsAnsweredWithTheRanOutAcceptedNotAShutdown() throws Exception {
        CommandStatus running = new CommandStatus(ID, "on", CommandStatus.Phase.RUNNING, null);
        when(queues.status(ID)).thenReturn(Optional.of(running));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAsyncSupported(true);
        DeferredResult<?> deferred = startWait(new CompletableFuture<>(), request);
        WebAsyncManager manager = WebAsyncUtils.getAsyncManager(request);
        manager.setAsyncWebRequest(new StandardServletAsyncWebRequest(request, new MockHttpServletResponse()));
        manager.startDeferredResultProcessing(deferred);
        assertThat(responses.pendingWaits()).isEqualTo(1);

        fireTimeout(request);

        ResponseEntity<?> answer = (ResponseEntity<?>) deferred.getResult();
        assertThat(answer.getStatusCode().value()).isEqualTo(202);
        assertThat(answer.getHeaders().getLocation()).hasToString("/v1/commands/" + ID);
        assertThat(answer.getHeaders().containsHeader(CommandResponses.PREFERENCE_APPLIED)).isFalse();
        assertThat(responses.pendingWaits()).isZero();
    }

    @Test
    void aTimedOutWaitOnACommandThatVanishedIsNotFound() throws Exception {
        when(queues.status(ID)).thenReturn(Optional.empty());
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.setAsyncSupported(true);
        DeferredResult<?> deferred = startWait(new CompletableFuture<>(), request);
        WebAsyncManager manager = WebAsyncUtils.getAsyncManager(request);
        manager.setAsyncWebRequest(new StandardServletAsyncWebRequest(request, new MockHttpServletResponse()));
        manager.startDeferredResultProcessing(deferred);

        fireTimeout(request);

        assertThat(((ResponseEntity<?>) deferred.getResult()).getStatusCode().value()).isEqualTo(404);
        assertThat(responses.pendingWaits()).isZero();
    }
}
