package org.gregochr.home.admin.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Executor;
import java.util.regex.Pattern;

import org.gregochr.home.admin.read.Read;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.json.Fields;
import org.gregochr.home.platform.core.json.Json;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.event.Level;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Reads one service over HTTP, for the pages (STEP-8 8a, "The service client"). Each read is one {@code GET} over
 * {@link DeadlineExchange}, which bounds the whole exchange, body included, and caps the body; it carries
 * {@code X-Client-Id: admin} and {@code Accept: application/json} and never an {@code Origin}.
 *
 * <p>A read never throws for a service that is down, slow or wrong: it answers a {@link Read.Missing} whose reason is
 * {@code unreachable}, {@code timeout}, {@code too-large}, {@code bad-json}, {@code status <n>} or, from
 * {@link #getNamingProblems}, {@code problem <slug>}. Logs name the
 * service and the kind of the read and the reason, never a body or an address. A failed read is logged at DEBUG; it
 * is logged at INFO only when a service's kind of read changes between working and failing, in either direction, so
 * a service that stays down is one INFO line and not one per refresh.
 */
public final class ServiceClient {

    /** The cap on a response body: 2 MiB. */
    public static final long MAX_BODY_BYTES = 2L * 1024 * 1024;

    /** The deepest nesting a response may have. */
    public static final int MAX_DEPTH = 32;

    private static final Logger LOG = LoggerFactory.getLogger(ServiceClient.class);

    private static final Set<Integer> OK = Set.of(200);

    /** The start of a problem's {@code type}, the platform's; this layer may not use its problem types. */
    static final String PROBLEM_PREFIX = "urn:home-control:problem:";

    /** The slug of a problem type, short and plain so that it is safe in a log line. */
    private static final Pattern SLUG = Pattern.compile("[a-z][a-z-]{0,39}");

    private static final JsonMapper MAPPER = Json.mapper(MAX_BODY_BYTES, MAX_DEPTH);

    private final String service;
    private final URI base;
    private final DeadlineExchange exchange;
    private final Duration deadline;
    private final Map<String, Boolean> failing = new ConcurrentHashMap<>();

    /**
     * Creates a client for one service.
     *
     * @param service the service's name, such as {@code sonos}, for the logs
     * @param base the service's base URL, {@code http://<host>:<port>}
     * @param http the HTTP client to send with; see {@link #httpClient}
     * @param deadline how long one read may take, body included
     */
    public ServiceClient(String service, URI base, HttpClient http, Duration deadline) {
        this.service = service;
        this.base = base;
        this.exchange = new DeadlineExchange(http, MAX_BODY_BYTES);
        this.deadline = deadline;
    }

    /**
     * Makes the HTTP client the app uses for one service: HTTP/1.1, the given executor, and a connect timeout.
     *
     * @param executor what runs the client's own work, a virtual-thread executor
     * @param connectTimeout how long a connect may take
     * @return the client
     */
    public static HttpClient httpClient(Executor executor, Duration connectTimeout) {
        return HttpClient.newBuilder().version(HttpClient.Version.HTTP_1_1).executor(executor)
            .connectTimeout(connectTimeout).build();
    }

    /**
     * Reads a JSON document, if the service answers {@code 200}.
     *
     * @param path the path, such as {@code /v1/state}
     * @param kind what is being read, such as {@code state}, for the logs
     * @return the parsed document, or why there is none
     */
    public Read<JsonNode> get(String path, String kind) {
        return read(path, kind, OK);
    }

    /**
     * Reads a JSON document, if the service answers {@code 200}, and says which problem it answered with if it does
     * not: the reason is {@code problem <slug>}, from the problem's {@code type}. Nothing else of the body is kept.
     *
     * @param path the path and query
     * @param kind what is being read, for the logs
     * @return the parsed document, or why there is none
     */
    public Read<JsonNode> getNamingProblems(String path, String kind) {
        return record(kind, answer(request(path), OK, true));
    }

    /**
     * Reads a health document: Spring's actuator answers {@code 503} with a JSON body when the service is down, and
     * that body is the answer.
     *
     * @param path the health path
     * @return the parsed document, or why there is none
     */
    public Read<JsonNode> getHealth(String path) {
        return read(path, "health", Set.of(200, 503));
    }

    /**
     * Reads one command's outcome. A {@code 404} is the expected answer for an id the service no longer holds
     * (outcomes are kept for 10 minutes), so it is returned as the answer, logged at {@code DEBUG} only and not
     * counted as a failing read.
     *
     * @param path the path, such as {@code /v1/commands/<id>}
     * @param kind what is being read, for the logs
     * @return the parsed document, or why there is none
     */
    public Read<JsonNode> getOutcome(String path, String kind) {
        Read<JsonNode> result = send(path, OK);
        if (result instanceof Read.Missing<JsonNode> missing && Read.statusWhy(404).equals(missing.why())) {
            LOG.debug("The {} {} read found nothing", service, kind);
            return result;
        }
        return record(kind, result);
    }

    private Read<JsonNode> read(String path, String kind, Set<Integer> accepted) {
        return record(kind, send(path, accepted));
    }

    private Read<JsonNode> send(String path, Set<Integer> accepted) {
        return answer(request(path), accepted, false);
    }

    private HttpRequest.Builder request(String path) {
        return HttpRequest.newBuilder(base.resolve(path)).GET()
            .header("X-Client-Id", AdminSettings.CLIENT_ID).header("Accept", "application/json");
    }

    private Read<JsonNode> record(String kind, Read<JsonNode> result) {
        boolean wasFailing = Boolean.TRUE.equals(failing.put(kind, result instanceof Read.Missing));
        if (result instanceof Read.Missing<JsonNode> missing) {
            LOG.atLevel(wasFailing ? Level.DEBUG : Level.INFO).log("The {} {} read failed: {}", service, kind,
                missing.why());
        } else if (wasFailing) {
            LOG.info("The {} {} read works again", service, kind);
        }
        return result;
    }

    private Read<JsonNode> answer(HttpRequest.Builder request, Set<Integer> accepted, boolean namingProblems) {
        Exchange outcome;
        try {
            outcome = exchange.send(request, deadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Read.Missing<>(Read.TIMEOUT);
        }
        return switch (outcome) {
            case Exchange.Answered answered -> accepted.contains(answered.status()) ? parse(answered.body())
                : new Read.Missing<>(why(answered, namingProblems));
            case Exchange.TooLarge _ -> new Read.Missing<>(Read.TOO_LARGE);
            case Exchange.TimedOut _ -> new Read.Missing<>(Read.TIMEOUT);
            case Exchange.Failed _ -> new Read.Missing<>(Read.UNREACHABLE);
        };
    }

    private static String why(Exchange.Answered answered, boolean namingProblems) {
        if (namingProblems && parse(answered.body()) instanceof Read.Got<JsonNode> problem) {
            String type = Fields.text(problem.value(), "type");
            if (type != null && type.startsWith(PROBLEM_PREFIX)) {
                String slug = type.substring(PROBLEM_PREFIX.length());
                if (SLUG.matcher(slug).matches()) {
                    return "problem " + slug;
                }
            }
        }
        return Read.statusWhy(answered.status());
    }

    private static Read<JsonNode> parse(byte[] body) {
        try {
            JsonNode tree = MAPPER.readTree(body);
            return tree.isMissingNode() ? new Read.Missing<>(Read.BAD_JSON) : new Read.Got<>(tree);
        } catch (JacksonException e) {
            return new Read.Missing<>(Read.BAD_JSON);
        }
    }
}
