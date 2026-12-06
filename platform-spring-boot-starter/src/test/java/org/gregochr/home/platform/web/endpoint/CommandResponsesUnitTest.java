package org.gregochr.home.platform.web.endpoint;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.mockito.Mockito.mock;
import static org.mockito.Mockito.when;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.CompletableFuture;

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
import org.springframework.mock.web.MockHttpServletRequest;
import org.springframework.web.context.request.async.DeferredResult;

/** The responder's paths that need a command to vanish or a wait to fail, which a real queue never does. */
@Tag("spring")
class CommandResponsesUnitTest {

    private static final CommandId ID = CommandId.parse("00000000-0000-0000-0000-000000000001").orElseThrow();

    private final CommandQueues queues = mock(CommandQueues.class);
    private final OutcomeStore outcomes = mock(OutcomeStore.class);
    private final CommandResponses responses = new CommandResponses(queues);

    private DeferredResult<?> startWait(CompletableFuture<CommandStatus> future) {
        when(queues.outcomes()).thenReturn(outcomes);
        when(outcomes.await(ID, Duration.ofSeconds(5))).thenReturn(future);
        MockHttpServletRequest request = new MockHttpServletRequest();
        request.addHeader("Prefer", "wait=5");
        return (DeferredResult<?>) responses.respond(request, ID);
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
}
