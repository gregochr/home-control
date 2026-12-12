package org.gregochr.home.platform.web.problem;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;

import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.junit.jupiter.api.Tag;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.ResponseEntity;

/** How a framework status becomes one of our problem types, and which responses carry a Retry-After. */
@Tag("spring")
class ProblemResponsesTest {

    @ParameterizedTest
    @CsvSource({"404,NOT_FOUND", "405,METHOD_NOT_ALLOWED", "406,NOT_ACCEPTABLE", "413,PAYLOAD_TOO_LARGE",
        "415,UNSUPPORTED_MEDIA_TYPE", "400,INVALID_REQUEST", "409,INVALID_REQUEST", "422,INVALID_REQUEST",
        "429,QUEUE_FULL", "500,INTERNAL", "502,INTERNAL", "503,SHUTTING_DOWN"})
    void aFrameworkStatusBecomesOurProblemType(int status, ProblemType expected) {
        Problem problem = ProblemResponses.framework(status, "what Spring said");
        assertThat(problem.type()).isEqualTo(expected);
        assertThat(problem.status()).isEqualTo(expected.status());
    }

    @Test
    void theFrameworksDetailIsKeptForA4xxAndDroppedForA5xx() {
        assertThat(ProblemResponses.framework(404, "No static resource x").detail()).isEqualTo("No static resource x");
        assertThat(ProblemResponses.framework(500, "java.lang.NullPointerException at Foo").detail())
            .doesNotContain("NullPointerException");
    }

    @Test
    void anEntityCarriesTheProblemsStatusTypeAndRetryAfter() {
        ResponseEntity<Object> entity = ProblemResponses.entity(new Problem(ProblemType.QUEUE_FULL, "Full", "Busy",
            Map.of()));
        assertThat(entity.getStatusCode().value()).isEqualTo(429);
        assertThat(entity.getHeaders().getContentType().toString()).isEqualTo("application/problem+json");
        assertThat(entity.getHeaders().getFirst("Retry-After")).isEqualTo("1");
    }

    @ParameterizedTest
    @CsvSource({"QUEUE_FULL,1", "RATE_LIMITED,1", "DEVICE_OFFLINE,5", "API_DISABLED,5", "SHUTTING_DOWN,5",
        "SUBSCRIBER_LIMIT,5", "BUSY,5", "NOT_FOUND,0", "STALE,0", "INTERNAL,0"})
    void retryAfterIsOneSecondForBackPressureFiveForOtherUnavailableAndNoneElse(ProblemType type, int seconds) {
        assertThat(ProblemResponses.retryAfterSeconds(type)).isEqualTo(seconds);
    }
}
