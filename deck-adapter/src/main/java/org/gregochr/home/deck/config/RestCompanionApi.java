package org.gregochr.home.deck.config;

import java.io.InterruptedIOException;
import java.net.http.HttpTimeoutException;
import java.nio.charset.StandardCharsets;

import org.gregochr.home.deck.companion.CompanionApi;
import org.gregochr.home.deck.companion.PushResult;
import org.gregochr.home.deck.companion.PushResults;
import org.gregochr.home.platform.core.time.Deadline;
import org.springframework.http.MediaType;
import org.springframework.web.client.RestClient;
import org.springframework.web.client.RestClientException;

/**
 * Sets a Companion custom variable with {@code POST /api/custom-variable/<name>/value}: {@code Content-Type:
 * text/plain; charset=utf-8}, the value's UTF-8 bytes as the body (empty for an empty value), no {@code Origin} and
 * no authentication (PLAN section 1, spike D1 and D2). It uses {@code exchange}, so no status is turned into an
 * exception: the status goes to {@link PushResults#of}, and a failure of the exchange becomes {@link
 * PushResult.Down}. The {@code RestClient} is built on {@link DeadlineRequestFactory} in production and on
 * {@code MockRestServiceServer} in the contract test.
 */
final class RestCompanionApi implements CompanionApi {

    private static final MediaType TEXT_UTF8 = new MediaType(MediaType.TEXT_PLAIN, StandardCharsets.UTF_8);

    private final RestClient client;

    RestCompanionApi(RestClient client) {
        this.client = client;
    }

    @Override
    public PushResult set(String name, String value, Deadline deadline) {
        try {
            int status = client.post().uri("/api/custom-variable/{name}/value", name).contentType(TEXT_UTF8)
                .attribute(DeadlineRequestFactory.DEADLINE, deadline).body(value.getBytes(StandardCharsets.UTF_8))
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
