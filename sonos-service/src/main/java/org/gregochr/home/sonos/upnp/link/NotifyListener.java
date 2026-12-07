package org.gregochr.home.sonos.upnp.link;

import com.sun.net.httpserver.HttpExchange;
import com.sun.net.httpserver.HttpServer;
import java.io.IOException;
import java.io.InputStream;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Collection;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Semaphore;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Supplier;
import org.gregochr.home.platform.core.liveness.Liveness;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * The NOTIFY listener (PLAN 5.8): a JDK {@link HttpServer} (Spring MVC does not route {@code NOTIFY}) with one
 * context, {@code /notify/}, a virtual-thread executor behind a semaphore, and the checks of {@link NotifyChecks}.
 * A request that cannot take a permit at once gets 503 before anything is read. It answers 200 as soon as the body
 * is in and processes the event asynchronously, in its subscription's lane. It never logs a body, a URI, a SID or
 * a token; the player's hashed id, the service and the outcome only. The 5 s request limit is the JDK's
 * ({@link NotifyServerFactory}).
 */
final class NotifyListener {

    /** What the listener needs from the subscriptions. */
    interface Target {

        /**
         * Finds the subscription a token belongs to.
         *
         * @param token the token
         * @return the subscription, if the token is held
         */
        Optional<TokenInfo> lookup(String token);

        /**
         * Hands over a checked event.
         *
         * @param token the token
         * @param event the event
         */
        void deliver(String token, Lane.Event event);

        /**
         * Reports a lost event on a verified subscription.
         *
         * @param key the player and service
         */
        void gap(LinkKey key);
    }

    private static final Logger LOG = LoggerFactory.getLogger(NotifyListener.class);
    private static final Duration EXHAUSTED_LIMIT = Duration.ofSeconds(60);
    private static final int UNAVAILABLE = 503;
    private static final int TOO_LARGE = 413;

    private final InetSocketAddress bind;
    private final Supplier<Optional<String>> expectedHost;
    private final Supplier<Collection<InetAddress>> playerHosts;
    private final Target target;
    private final Semaphore permits;
    private final long maxBody;
    private final Clock clock;
    private final AtomicReference<Instant> exhaustedSince = new AtomicReference<>();
    private HttpServer server;
    private ExecutorService executor;

    NotifyListener(InetSocketAddress bind, Supplier<Optional<String>> expectedHost,
                   Supplier<Collection<InetAddress>> playerHosts, Target target, LinkTimings timings, Clock clock) {
        this.bind = bind;
        this.expectedHost = expectedHost;
        this.playerHosts = playerHosts;
        this.target = target;
        this.permits = new Semaphore(timings.listenerPermits());
        this.maxBody = timings.maxBodyBytes();
        this.clock = clock;
    }

    synchronized void start() throws IOException {
        if (server != null) {
            return;
        }
        HttpServer created = NotifyServerFactory.create(bind);
        executor = Executors.newVirtualThreadPerTaskExecutor();
        created.createContext("/notify/", this::handle);
        created.setExecutor(executor);
        created.start();
        server = created;
    }

    synchronized void stop() {
        if (server == null) {
            return;
        }
        server.stop(0);
        executor.shutdownNow();
        server = null;
    }

    synchronized boolean running() {
        return server != null;
    }

    synchronized int port() {
        return server.getAddress().getPort();
    }

    /**
     * The listener's liveness: started and not stopped, and the permits not exhausted for more than 60 s.
     *
     * @return the check's result
     */
    Liveness liveness() {
        if (!running()) {
            return Liveness.failing("the NOTIFY listener is not running");
        }
        Instant since = exhaustedSince.get();
        if (permits.availablePermits() == 0 && since != null
            && Duration.between(since, clock.instant()).compareTo(EXHAUSTED_LIMIT) > 0) {
            return Liveness.failing("the NOTIFY listener has had no free permit for over 60 s");
        }
        return Liveness.OK;
    }

    private void handle(HttpExchange exchange) throws IOException {
        if (!permits.tryAcquire()) {
            exhaustedSince.compareAndSet(null, clock.instant());
            exchange.getResponseHeaders().add("Connection", "close");
            reply(exchange, UNAVAILABLE);
            return;
        }
        exhaustedSince.set(null);
        try {
            process(exchange);
        } finally {
            permits.release();
            exchange.close();
        }
    }

    private void process(HttpExchange exchange) throws IOException {
        Map<String, String> headers = new HashMap<>();
        exchange.getRequestHeaders().forEach((name, values) -> headers.put(name.toLowerCase(Locale.ROOT),
            values.get(0)));
        NotifyChecks.Request request = new NotifyChecks.Request(exchange.getRequestMethod(),
            exchange.getRequestURI().getPath(), headers, exchange.getRemoteAddress().getAddress());
        NotifyChecks.Decision decision = NotifyChecks.check(request, expectedHost.get(), playerHosts.get(),
            target::lookup, maxBody);
        if (!decision.accepted()) {
            if (decision.status() == TOO_LARGE) {
                lost(decision.verified(), headers.get("content-length"));
            }
            reply(exchange, decision.status());
            return;
        }
        String body = readBody(exchange.getRequestBody());
        if (body == null) {
            lost(decision.verified(), "over the cap");
            reply(exchange, TOO_LARGE);
            return;
        }
        reply(exchange, NotifyChecks.STATUS_OK);
        target.deliver(decision.token(), new Lane.Event(decision.sid(), decision.seq(), body));
    }

    /** Reads the body up to the cap; null if it is longer. A chunked body is decoded by the server. */
    private String readBody(InputStream in) throws IOException {
        byte[] bytes = in.readNBytes((int) maxBody + 1);
        return bytes.length > maxBody ? null : new String(bytes, StandardCharsets.UTF_8);
    }

    /** A 413 on a verified subscription is a lost event: it is a gap, and only the size is logged. */
    private void lost(TokenInfo verified, String size) {
        if (verified != null) {
            LOG.warn("A NOTIFY was too large and was not read; a full read is requested key={} size={}",
                verified.key(), size);
            target.gap(verified.key());
        }
    }

    private static void reply(HttpExchange exchange, int status) throws IOException {
        exchange.sendResponseHeaders(status, -1);
    }
}
