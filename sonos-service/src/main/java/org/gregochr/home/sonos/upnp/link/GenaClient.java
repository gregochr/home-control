package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Clock;
import java.time.Duration;
import java.util.regex.Matcher;
import java.util.regex.Pattern;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Reason;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Sends the GENA requests: SUBSCRIBE, a renewal (SUBSCRIBE with a SID) and UNSUBSCRIBE. Each is bounded by a
 * duration the caller gives, counted from the moment the call starts and covering the body. The duration is passed
 * on as it is, so no clock is read and a step of the wall clock cannot change it. None throws for a
 * device failure, and nothing here logs a SID, a token or a body.
 */
final class GenaClient implements AutoCloseable {

    private static final Logger LOG = LoggerFactory.getLogger(GenaClient.class);
    private static final Pattern SID = Pattern.compile("[A-Za-z0-9:_.-]{1,128}");
    private static final Pattern TIMEOUT = Pattern.compile("Second-(\\d{1,9})", Pattern.CASE_INSENSITIVE);
    private static final int HTTP_OK = 200;
    private static final int HTTP_UNAUTHORIZED = 401;
    private static final int HTTP_FORBIDDEN = 403;
    private static final int HTTP_PRECONDITION_FAILED = 412;
    private static final int MIN_TIMEOUT = 60;
    private static final int MAX_TIMEOUT = 86_400;
    /** The lease asked for, and the one assumed when the speaker's answer is unusable. */
    static final int REQUESTED_SECONDS = 1800;

    private final HttpClient http;
    private final DeadlineExchange exchange;

    /** The clock is only the exchange's, for its wall-clock overload, which this client never calls. */
    GenaClient(Clock clock, Duration connectTimeout, long maxBodyBytes) {
        this.http = HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).connectTimeout(connectTimeout)
            .build();
        this.exchange = new DeadlineExchange(http, clock, maxBodyBytes);
    }

    GenaResult subscribe(InetSocketAddress target, EventService service, String callback, Duration within) {
        HttpRequest.Builder request = request(target, service, "SUBSCRIBE")
            .header("CALLBACK", "<" + callback + ">").header("NT", "upnp:event")
            .header("TIMEOUT", "Second-" + REQUESTED_SECONDS);
        return grant(send(request, within));
    }

    GenaResult renew(InetSocketAddress target, EventService service, String sid, Duration within) {
        HttpRequest.Builder request = request(target, service, "SUBSCRIBE").header("SID", sid)
            .header("TIMEOUT", "Second-" + REQUESTED_SECONDS);
        return grant(send(request, within));
    }

    GenaResult unsubscribe(InetSocketAddress target, EventService service, String sid, Duration within) {
        Exchange result = send(request(target, service, "UNSUBSCRIBE").header("SID", sid), within);
        if (result instanceof Exchange.Answered answered && answered.status() == HTTP_OK) {
            return new GenaResult.Released();
        }
        return failure(result);
    }

    @Override
    public void close() {
        http.close();
    }

    static String path(EventService service) {
        return switch (service) {
            case AV_TRANSPORT -> "/MediaRenderer/AVTransport/Event";
            case RENDERING_CONTROL -> "/MediaRenderer/RenderingControl/Event";
            case ZONE_GROUP_TOPOLOGY -> "/ZoneGroupTopology/Event";
            case CONTENT_DIRECTORY -> "/MediaServer/ContentDirectory/Event";
        };
    }

    private static HttpRequest.Builder request(InetSocketAddress target, EventService service, String method) {
        return HttpRequest.newBuilder(URI.create("http://" + target.getAddress().getHostAddress() + ":"
            + target.getPort() + path(service))).method(method, HttpRequest.BodyPublishers.noBody());
    }

    private Exchange send(HttpRequest.Builder request, Duration within) {
        try {
            return exchange.send(request, within);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Exchange.TimedOut();
        }
    }

    private static GenaResult grant(Exchange result) {
        if (!(result instanceof Exchange.Answered answered) || answered.status() != HTTP_OK) {
            return failure(result);
        }
        String sid = answered.headers().firstValue("SID").map(String::strip).orElse("");
        if (!SID.matcher(sid).matches()) {
            return new GenaResult.Failed();
        }
        return new GenaResult.Granted(sid, timeoutSeconds(answered.headers().firstValue("TIMEOUT").orElse("")));
    }

    private static int timeoutSeconds(String header) {
        Matcher matcher = TIMEOUT.matcher(header.strip());
        if (matcher.matches()) {
            int seconds = Integer.parseInt(matcher.group(1));
            if (seconds >= MIN_TIMEOUT && seconds <= MAX_TIMEOUT) {
                return seconds;
            }
        }
        LOG.warn("A speaker's lease was missing or out of range; {} seconds is assumed", REQUESTED_SECONDS);
        return REQUESTED_SECONDS;
    }

    static GenaResult failure(Exchange result) {
        return switch (result) {
            case Exchange.Answered answered -> switch (answered.status()) {
                case HTTP_UNAUTHORIZED, HTTP_FORBIDDEN -> new GenaResult.Disabled();
                case HTTP_PRECONDITION_FAILED -> new GenaResult.PreconditionFailed();
                default -> new GenaResult.Failed();
            };
            case Exchange.TimedOut timedOut -> new GenaResult.TimedOut();
            case Exchange.TooLarge tooLarge -> new GenaResult.Failed();
            case Exchange.Failed failed -> switch (failed.kind()) {
                case CONNECT_REFUSED -> new GenaResult.Unreachable(Reason.CONNECT_REFUSED);
                case NO_ROUTE -> new GenaResult.Unreachable(Reason.NO_ROUTE);
                case RESET, OTHER -> new GenaResult.Failed();
            };
        };
    }
}
