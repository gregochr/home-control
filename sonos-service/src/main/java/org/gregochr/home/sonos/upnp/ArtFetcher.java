package org.gregochr.home.sonos.upnp;

import java.net.ProxySelector;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Optional;

import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;

/**
 * Fetches one image from a URL it is given, and checks what comes back (STEP-8, "The client"). It decides nothing
 * about <em>where</em> it may fetch from: that is {@code LinkArtSource}'s, which builds the URL. What it does decide
 * is how the fetch is made and what is accepted:
 * <ul>
 *   <li>its own {@link HttpClient}: HTTP/1.1, redirects never followed, no proxy, no cookies;
 *   <li>one exchange over {@link DeadlineExchange}, bounded by the caller's deadline (the body included) and a body
 *       cap;
 *   <li>a 3xx is refused and never followed; only 404 and 410 mean the speaker has no such art; every other status
 *       that is not a 200, and a failed connection, are the speaker's error;
 *   <li>a 200 must say {@code image/jpeg} or {@code image/png}, and the bytes must be that same type with a size
 *       within the limits of {@link ImageType}. The image is never decoded.
 * </ul>
 * It logs nothing and never throws for a device failure.
 */
public final class ArtFetcher implements AutoCloseable {

    private static final int OK = 200;
    private static final int REDIRECT_FIRST = 300;
    private static final int REDIRECT_LAST = 399;
    private static final int NOT_FOUND = 404;
    private static final int GONE = 410;
    private static final ImageType.Limits UNLIMITED = new ImageType.Limits(Integer.MAX_VALUE, Long.MAX_VALUE);

    private final HttpClient http;
    private final DeadlineExchange exchange;

    /**
     * Creates a fetcher with its own client.
     *
     * @param connectTimeout how long a connect may take (1 s in production)
     * @param maxBodyBytes the most body bytes read (1 MiB in production)
     */
    public ArtFetcher(Duration connectTimeout, long maxBodyBytes) {
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1)
            .followRedirects(HttpClient.Redirect.NEVER).proxy(ProxySelector.of(null))
            .connectTimeout(connectTimeout).build();
        this.exchange = new DeadlineExchange(http, maxBodyBytes);
    }

    /**
     * Fetches an image.
     *
     * @param target the URL to fetch
     * @param deadline when the fetch must be over, the body included
     * @return what came of it
     */
    public ArtResult fetch(URI target, Deadline deadline) {
        Exchange result;
        try {
            result = exchange.send(HttpRequest.newBuilder(target).GET().header("Accept", "image/jpeg, image/png"),
                deadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new ArtResult.Interrupted();
        }
        return switch (result) {
            case Exchange.Answered answered -> nonImage(answered.status())
                .orElseGet(() -> image(answered.headers().firstValue("Content-Type").orElse(null),
                    answered.body()));
            case Exchange.TooLarge tooLarge -> nonImage(tooLarge.status())
                .orElseGet(() -> new ArtResult.Refused(ArtRefusal.TOO_LARGE));
            case Exchange.Failed _ -> new ArtResult.SpeakerError();
            case Exchange.TimedOut _ -> new ArtResult.TimedOut();
        };
    }

    @Override
    public void close() {
        http.close();
    }

    /** What a status that is not a 200 means, or empty for a 200. */
    private static Optional<ArtResult> nonImage(int status) {
        if (status == OK) {
            return Optional.empty();
        }
        if (status >= REDIRECT_FIRST && status <= REDIRECT_LAST) {
            return Optional.of(new ArtResult.Refused(ArtRefusal.REDIRECT));
        }
        return Optional.of(status == NOT_FOUND || status == GONE ? new ArtResult.NotFound()
            : new ArtResult.SpeakerError());
    }

    private static ArtResult image(String contentType, byte[] body) {
        Optional<ImageType> claimed = ImageType.fromContentType(contentType);
        if (claimed.isEmpty()) {
            return new ArtResult.Refused(ArtRefusal.CONTENT_TYPE);
        }
        Optional<ImageType.Image> measured = ImageType.inspect(body, UNLIMITED);
        if (measured.isEmpty() || measured.get().type() != claimed.get()) {
            return new ArtResult.Refused(ArtRefusal.CONTENT);
        }
        return ImageType.inspect(body).isPresent() ? new ArtResult.Image(claimed.get(), body)
            : new ArtResult.Refused(ArtRefusal.DIMENSIONS);
    }
}
