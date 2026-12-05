package org.gregochr.home.platform.core.problem;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.util.HashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;

class ProblemTest {

    @Test
    void exposesTypeUriAndStatusFromTheType() {
        Problem problem = new Problem(ProblemType.QUEUE_FULL, "Queue full", "16 commands are waiting", null);
        assertThat(problem.typeUri()).isEqualTo("urn:home-control:problem:queue-full");
        assertThat(problem.status()).isEqualTo(429);
        assertThat(problem.title()).isEqualTo("Queue full");
        assertThat(problem.detail()).isEqualTo("16 commands are waiting");
    }

    @Test
    void nullExtensionsBecomeEmpty() {
        assertThat(new Problem(ProblemType.INTERNAL, "Internal error", null, null).extensions()).isEmpty();
    }

    @Test
    void copiesExtensionsAndKeepsTheirOrder() {
        Map<String, String> source = new HashMap<>();
        source.put("retryAfter", "2");
        Problem problem = new Problem(ProblemType.RATE_LIMITED, "Rate limited", null, source);
        source.put("later", "x");
        assertThat(problem.extensions()).containsExactly(Map.entry("retryAfter", "2"));
        assertThatThrownBy(() -> problem.extensions().put("x", "y")).isInstanceOf(UnsupportedOperationException.class);
    }

    @ParameterizedTest
    @ValueSource(strings = {"type", "title", "status", "detail"})
    void rejectsExtensionsNamedLikeStandardMembers(String name) {
        Map<String, String> extensions = Map.of(name, "x");
        assertThatIllegalArgumentException()
            .isThrownBy(() -> new Problem(ProblemType.CONFLICT, "Conflict", null, extensions))
            .withMessage("Extension '" + name + "' clashes with a standard member");
    }

    @Test
    void rejectsMissingTypeAndTitle() {
        assertThatNullPointerException().isThrownBy(() -> new Problem(null, "t", null, null)).withMessage("type");
        assertThatNullPointerException().isThrownBy(() -> new Problem(ProblemType.CONFLICT, null, null, null))
            .withMessage("title");
    }

    @Test
    void rejectedExceptionCarriesItsProblem() {
        Problem problem = new Problem(ProblemType.SHUTTING_DOWN, "Shutting down", null, null);
        CommandRejectedException exception = new CommandRejectedException(problem);
        assertThat(exception.problem()).isSameAs(problem);
        assertThat(exception).hasMessage("Shutting down");
    }

    @Test
    void rejectedExceptionNeedsAProblem() {
        assertThatNullPointerException().isThrownBy(() -> new CommandRejectedException(null))
            .withMessage("problem");
    }
}
