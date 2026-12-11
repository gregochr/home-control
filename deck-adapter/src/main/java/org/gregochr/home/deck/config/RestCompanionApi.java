package org.gregochr.home.deck.config;

import java.io.InterruptedIOException;
import java.net.http.HttpTimeoutException;

import org.gregochr.home.deck.companion.CompanionApi;
import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.deck.companion.PushResults;
import org.gregochr.home.platform.core.time.Deadline;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;
import tools.jackson.databind.json.JsonMapper;

/**
 * Sets a Companion custom variable with {@code POST /api/custom-variable/<name>/value}: {@code Content-Type:
 * application/json}, the value encoded as a JSON string (always a string, so an empty value is {@code ""}), no
 * {@code Origin} and no authentication. Companion 5.1.3 answers 400 to an empty {@code text/plain} body and trims a
 * {@code text/plain} value, but takes a JSON string as it is ({@code HttpApi.ts} {@code
 * #customVariableSetValue}). It uses {@code exchange}, so no status is turned into an exception: the status goes to
 * {@link PushResults#of}, and a failure of the exchange becomes {@link PushResult.Down}. The {@code RestClient} is
 * built on {@link DeadlineRequestFactory} in production and on {@code MockRestServiceServer} in the contract test.
 */
final class RestCompanionApi implements CompanionApi {

    private static final JsonMapper MAPPER = JsonMapper.builder().build();

    private final RestClient client;

    RestCompanionApi(RestClient client) {
        this.client = client;
    }

    @Override
    public PushResult set(String name, String value, Deadline deadline) {
        try {
            int status = client.post().uri("/api/custom-variable/{name}/value", name)
                .contentType(MediaType.APPLICATION_JSON).attribute(DeadlineRequestFactory.DEADLINE, deadline)
                .body(MAPPER.writeValueAsBytes(value))
                .exchange((request, response) -> response.getStatusCode().value());
            return PushResults.of(status);
        } catch (RestClientException e) {
            if (e.getCause() instanceof InterruptedIOException) {
                return new PushResult.Interrupted();
            }
            return new PushResult.Down(kind(e.getCause()));
        }
    }

    /** One word for why the exchange failed: never the message, which names the URL. */
    private static String kind(Throwable cause) {
        if (cause instanceof HttpTimeoutException) {
            return "timeout";
        }
        return cause instanceof DeadlineFailure failure ? failure.kind() : "io";
    }
}
