package org.gregochr.home.platform.core.problem;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Arrays;
import java.util.LinkedHashMap;
import java.util.Map;

import org.junit.jupiter.api.Test;

class ProblemTypeTest {

    /** The table in docs/STEP-2.md, row for row. */
    private static final Map<ProblemType, String> EXPECTED = new LinkedHashMap<>();

    static {
        EXPECTED.put(ProblemType.UNKNOWN_RESOURCE, "unknown-resource 404");
        EXPECTED.put(ProblemType.NOT_FOUND, "not-found 404");
        EXPECTED.put(ProblemType.INVALID_REQUEST, "invalid-request 400");
        EXPECTED.put(ProblemType.METHOD_NOT_ALLOWED, "method-not-allowed 405");
        EXPECTED.put(ProblemType.NOT_ACCEPTABLE, "not-acceptable 406");
        EXPECTED.put(ProblemType.UNSUPPORTED_MEDIA_TYPE, "unsupported-media-type 415");
        EXPECTED.put(ProblemType.FORBIDDEN_ORIGIN, "forbidden-origin 403");
        EXPECTED.put(ProblemType.CONFLICT, "conflict 409");
        EXPECTED.put(ProblemType.STALE, "stale 409");
        EXPECTED.put(ProblemType.QUEUE_FULL, "queue-full 429");
        EXPECTED.put(ProblemType.DEVICE_OFFLINE, "device-offline 503");
        EXPECTED.put(ProblemType.SOURCE_UNAVAILABLE, "source-unavailable 503");
        EXPECTED.put(ProblemType.API_DISABLED, "api-disabled 503");
        EXPECTED.put(ProblemType.RATE_LIMITED, "rate-limited 503");
        EXPECTED.put(ProblemType.BUSY, "busy 503");
        EXPECTED.put(ProblemType.SHUTTING_DOWN, "shutting-down 503");
        EXPECTED.put(ProblemType.SUBSCRIBER_LIMIT, "subscriber-limit 503");
        EXPECTED.put(ProblemType.PAYLOAD_TOO_LARGE, "payload-too-large 413");
        EXPECTED.put(ProblemType.DEVICE_ERROR, "device-error 502");
        EXPECTED.put(ProblemType.DEVICE_TIMEOUT, "device-timeout 504");
        EXPECTED.put(ProblemType.INTERNAL, "internal 500");
    }

    @Test
    void everyTypeHasItsSlugAndStatus() {
        for (Map.Entry<ProblemType, String> row : EXPECTED.entrySet()) {
            ProblemType type = row.getKey();
            assertThat(type.slug() + " " + type.status()).as(type.name()).isEqualTo(row.getValue());
        }
    }

    @Test
    void theTableCoversEveryType() {
        assertThat(EXPECTED.keySet()).containsExactlyInAnyOrder(ProblemType.values());
        assertThat(Arrays.stream(ProblemType.values()).map(ProblemType::slug)).doesNotHaveDuplicates();
    }

    @Test
    void theThreeTypesOfTheApiReviewHaveTheirUris() {
        assertThat(ProblemType.DEVICE_ERROR.uri()).isEqualTo("urn:home-control:problem:device-error");
        assertThat(ProblemType.DEVICE_TIMEOUT.uri()).isEqualTo("urn:home-control:problem:device-timeout");
        assertThat(ProblemType.PAYLOAD_TOO_LARGE.uri()).isEqualTo("urn:home-control:problem:payload-too-large");
    }

    @Test
    void uriIsTheUrnPrefixAndTheSlug() {
        assertThat(ProblemType.QUEUE_FULL.uri()).isEqualTo("urn:home-control:problem:queue-full");
        assertThat(ProblemType.URI_PREFIX).isEqualTo("urn:home-control:problem:");
    }
}
