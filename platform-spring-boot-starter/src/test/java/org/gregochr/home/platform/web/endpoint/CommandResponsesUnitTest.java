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
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.OutcomeStore;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.state.CancelReason;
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
    private static final CommandId OTHER = CommandId.parse("00000000-0000-0000-0000-000000000002").orElseThrow();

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
    void aCancelledRampIsAnsweredWith200AndTheCommandsStatus() {
        CommandStatus status = new CommandStatus(ID, "ramp", CommandStatus.Phase.FINAL,
            new Outcome.Cancelled(CancelReason.DELETED, null));

        ResponseEntity<?> response = responses.cancellation(new RampCommands.Cancellation.Cancelled(status));

        assertThat(response.getStatusCode().value()).isEqualTo(200);
        assertThat(response.getBody()).isEqualTo(EventCodec.CommandWire.of(status));
    }

    @Test
    void aDeleteWithNoRampIs404NotFoundWithReasonNoRamp() {
        ResponseEntity<?> response = responses.cancellation(new RampCommands.Cancellation.NoRamp());

        assertThat(response.getStatusCode().value()).isEqualTo(404);
        assertThat(response.getBody()).isInstanceOfSatisfying(EventCodec.ProblemWire.class, problem -> {
            assertThat(problem.type()).isEqualTo("urn:home-control:problem:not-found");
            assertThat(problem.extensions()).containsEntry("reason", "no-ramp");
        });
        assertThat(response.getHeaders().getContentType().toString()).isEqualTo("application/problem+json");
    }

    @Test
    void aDeleteOfARampThatIsEndingIs409ConflictWithReasonRampEnding() {
        ResponseEntity<?> response = responses.cancellation(new RampCommands.Cancellation.Ending(ID));

        assertThat(response.getStatusCode().value()).isEqualTo(409);
        assertThat(response.getBody()).isInstanceOfSatisfying(EventCodec.ProblemWire.class, problem -> {
            assertThat(problem.type()).isEqualTo("urn:home-control:problem:conflict");
            assertThat(problem.extensions()).containsEntry("reason", "ramp-ending");
        });
    }

    @Test
    void acceptingACommandTheQueuesNeverHeardOfIsNotFound() {
        when(queues.status(ID)).thenReturn(Optional.empty());
        assertThatThrownBy(() -> responses.accepted(ID)).isInstanceOfSatisfying(CommandRejectedException.class,
            rejected -> assertThat(rejected.problem().type()).isEqualTo(ProblemType.NOT_FOUND));
    }

    @Test
    void aWaitOnACancelledCommandIsAnsweredWith200AndItsOwnOutcomeBecauseBeingCancelledIsNotAFailure() {
        CommandStatus cancelled = new CommandStatus(ID, "ramp", CommandStatus.Phase.FINAL,
            new Outcome.Cancelled(CancelReason.OVERRIDDEN, OTHER));
        when(queues.outcomes()).thenReturn(outcomes);
        when(outcomes.await(ID, Duration.ofSeconds(5)))
            .thenReturn(CompletableFuture.completedFuture(cancelled));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Prefer", "wait=5");

        ResponseEntity<?> answer = (ResponseEntity<?>) responses.respond(request, ID);

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(answer.getHeaders().getFirst(CommandResponses.PREFERENCE_APPLIED)).isEqualTo("wait");
        EventCodec.CommandWire body = (EventCodec.CommandWire) answer.getBody();
        assertThat(body.commandId()).isEqualTo(ID.toString());
        assertThat(body.status()).isEqualTo("cancelled");
        assertThat(body.cancelReason()).isEqualTo("overridden");
        assertThat(body.byCommandId()).isEqualTo(OTHER.toString());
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

    private ResponseEntity<?> rampAnswer(CommandStatus status, boolean installed) {
        when(queues.outcomes()).thenReturn(outcomes);
        when(outcomes.awaitStarted(ID, Duration.ofSeconds(5)))
            .thenReturn(CompletableFuture.completedFuture(new OutcomeStore.Started(status, installed)));
        when(queues.status(ID)).thenReturn(Optional.of(status));
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Prefer", "wait=5");
        return (ResponseEntity<?>) responses.respondRamp(request, ID);
    }

    @Test
    void aRampThatStartedIsAnswered202WithRunningAndThePreferenceApplied() {
        ResponseEntity<?> answer = rampAnswer(new CommandStatus(ID, "ramp", CommandStatus.Phase.RUNNING, null), true);

        assertThat(answer.getStatusCode().value()).isEqualTo(202);
        assertThat(answer.getHeaders().getFirst(CommandResponses.PREFERENCE_APPLIED)).isEqualTo("wait");
        assertThat(answer.getHeaders().getLocation()).hasToString("/v1/commands/" + ID);
    }

    @Test
    void aRampThatIsNotInstalledYetIsAnswered202WithoutThePreferenceApplied() {
        ResponseEntity<?> answer = rampAnswer(new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null), false);

        assertThat(answer.getStatusCode().value()).isEqualTo(202);
        assertThat(answer.getHeaders().containsHeader(CommandResponses.PREFERENCE_APPLIED)).isFalse();
    }

    @Test
    void aRampThatEndedBeforeItStartedIsAnsweredLikeAnyCommandThatEnded() {
        CommandStatus cancelled = new CommandStatus(ID, "ramp", CommandStatus.Phase.FINAL,
            new Outcome.Cancelled(CancelReason.DELETED, null));
        when(queues.outcomes()).thenReturn(outcomes);
        when(outcomes.find(ID)).thenReturn(Optional.empty());

        ResponseEntity<?> answer = rampAnswer(cancelled, false);

        assertThat(answer.getStatusCode().value()).isEqualTo(200);
        assertThat(((EventCodec.CommandWire) answer.getBody()).status()).isEqualTo("cancelled");
    }

    @Test
    void aRampPostedWithoutAWaitIsAnswered202() {
        when(queues.status(ID)).thenReturn(Optional.of(new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED,
            null)));

        ResponseEntity<?> answer = (ResponseEntity<?>) responses.respondRamp(new MockHttpServletRequest(), ID);

        assertThat(answer.getStatusCode().value()).isEqualTo(202);
        assertThat(answer.getHeaders().containsHeader(CommandResponses.PREFERENCE_APPLIED)).isFalse();
    }
}
