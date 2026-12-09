package org.gregochr.home.sonos.upnp;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.OptionalInt;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.BadReason;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Step;

/**
 * Sends requests to one speaker's UPnP port, over one JDK {@link HttpClient} (HTTP/1.1) and the platform's
 * {@link DeadlineExchange}, and turns what comes back into a {@link CallResult} (STEP-4, "SOAP").
 *
 * <p>Each call is bounded by the earlier of its own limit and the command's deadline, and the limit covers the body.
 * Both are on the monotonic ticker, so a step of the wall clock changes neither. A stale pooled connection (a reset
 * before any response bytes) is retried once, at once, on a new connection, but only for an idempotent action, and
 * the retry is bounded by the same deadline: it gets only the time that is left. For {@code Next} and
 * {@code Previous} the first reset fails the call as a {@link BadReason#CONNECTION_RESET} bad answer, because the
 * speaker may have acted. It never logs a body.
 */
public final class SpeakerClient implements AutoCloseable {

    private static final int HTTP_OK = 200;
    private static final int HTTP_SERVER_ERROR = 500;

    private final HttpClient http;
    private final DeadlineExchange exchange;
    private final LongSupplier ticker;
    private final Duration callTimeout;

    /**
     * Creates a client.
     *
     * @param clock the platform's clock, which the exchange holds for its wall-clock overload that this client does
     *     not call
     * @param ticker the monotonic source every call's deadline is measured on: the one the commands' deadlines are on
     * @param connectTimeout how long a connect may take (2 s in production)
     * @param callTimeout a call's own limit (5 s in production)
     * @param maxBodyBytes the most body bytes read from an answer (2 MiB in production)
     */
    public SpeakerClient(Clock clock, LongSupplier ticker, Duration connectTimeout, Duration callTimeout,
                         long maxBodyBytes) {
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout)
            .build();
        this.exchange = new DeadlineExchange(http, clock, maxBodyBytes);
        this.ticker = ticker;
        this.callTimeout = callTimeout;
    }

    /**
     * Sends a SOAP action.
     *
     * @param target the speaker's address
     * @param action the action
     * @param args its arguments, in declared order
     * @param deadline when the command that wants this call must be over
     * @return the response's output arguments, or why the call failed
     */
    public CallResult<Map<String, String>> soap(InetSocketAddress target, Action action, List<SoapArg> args,
                                                Deadline deadline) {
        String body = SoapEnvelopeWriter.write(action, args);
        return send(() -> request(target, action.service().controlPath())
                .header("Content-Type", "text/xml; charset=\"utf-8\"")
                .header("SOAPACTION", action.soapActionHeader())
                .POST(HttpRequest.BodyPublishers.ofString(body, StandardCharsets.UTF_8)),
            action.step(), action.idempotent(), deadline, (status, text) -> readSoap(status, text, action));
    }

    /**
     * Fetches a document with a plain GET.
     *
     * @param target the speaker's address
     * @param path the path, starting with a slash
     * @param step the step to report a failure at
     * @param deadline when the command that wants this call must be over
     * @return the body of a 200 answer, or why the call failed
     */
    public CallResult<String> get(InetSocketAddress target, String path, Step step, Deadline deadline) {
        return send(() -> request(target, path).GET(), step, true, deadline, (status, text) -> status == HTTP_OK
            ? new CallResult.Ok<>(text) : new CallResult.BadAnswer<>(step, BadReason.HTTP_STATUS));
    }

    @Override
    public void close() {
        http.close();
    }

    private static HttpRequest.Builder request(InetSocketAddress target, String path) {
        return HttpRequest.newBuilder(URI.create("http://" + target.getAddress().getHostAddress() + ":"
            + target.getPort() + path));
    }

    private static CallResult<Map<String, String>> readSoap(int status, String text, Action action) {
        try {
            if (status == HTTP_OK) {
                return new CallResult.Ok<>(SoapResponseParser.parse(text, action));
            }
            if (status == HTTP_SERVER_ERROR) {
                OptionalInt code = FaultParser.errorCode(text);
                if (code.isPresent()) {
                    return new CallResult.Refused<>(UpnpFaults.refusal(code.getAsInt()), code.getAsInt(),
                        action.step());
                }
            }
            return new CallResult.BadAnswer<>(action.step(), BadReason.HTTP_STATUS);
        } catch (XmlRejectedException e) {
            return new CallResult.BadAnswer<>(action.step(), e.rejection().badReason());
        }
    }

    private <T> CallResult<T> send(Supplier<HttpRequest.Builder> request, Step step,
                                   boolean idempotent, Deadline deadline, ExchangeResults.Reader<T> reader) {
        Deadline own = Deadline.after(ticker, callTimeout);
        if (!deadline.isOn(ticker)) {
            throw new IllegalArgumentException("Deadlines on different tickers cannot be compared");
        }
        // The call's own limit wins a tie: only a command deadline strictly earlier than it takes over.
        boolean ownFirst = deadline.tick() - own.tick() >= 0;
        Deadline limit = ownFirst ? own : deadline;
        try {
            Exchange result = exchange.send(request.get(), limit);
            if (idempotent && ExchangeResults.isStaleConnection(result)) {
                result = exchange.send(request.get(), limit);
            }
            return ExchangeResults.interpret(result, step, idempotent, ownFirst, reader);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new CallResult.TimedOut<>(step, false);
        }
    }
}
