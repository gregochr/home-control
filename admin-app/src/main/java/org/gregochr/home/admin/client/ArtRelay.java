package org.gregochr.home.admin.client;

import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.time.Duration;
import java.util.Arrays;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.function.LongSupplier;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.admin.read.Checks;
import org.gregochr.home.admin.settings.AdminSettings;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.media.ImageType;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Relays one image from sonos-service to the browser (STEP-8 8d). It checks its input, takes one of four slots, asks
 * the service for the art with a deadline and a size cap, checks the answer again and gives back an image or nothing.
 * It never throws for a service that is down, slow or wrong, and it says no more than "not found" about any failure.
 *
 * <p>The input is the path below {@code /art} and the query string, exactly as the browser sent them, and it is
 * checked here in full: {@code /sonos/rooms/<key>} or {@code /sonos/favourites/<alias>} with a valid key, and the
 * query {@code v=<art id>} with nothing else. Anything else is refused with no call made.
 *
 * <p>Nothing in this class logs a key, an art id, a path or a header: a failure is logged by its kind only.
 *
 * <p>The answer is checked again because the admin's origin must never serve anything but an image: the status is 200,
 * the {@code Content-Type} names JPEG or PNG, and the bytes are one, of the same type, within the platform's size
 * limits. The answer may be kept for a day ({@code immutable}) only when the service's {@code ETag} is the id the page
 * asked for, so a browser never keeps new bytes under an old id.
 */
public final class ArtRelay {

    /** The cap on an image: 1 MiB. */
    public static final long MAX_BODY_BYTES = 1024L * 1024;

    /** How long one relay may take, the wait for a slot excluded. */
    public static final Duration DEADLINE = Duration.ofSeconds(4);

    /** The most relays at one time. */
    public static final int SLOTS = 4;

    /** How long a relay waits for a slot before it gives up. */
    public static final Duration SLOT_WAIT = Duration.ofMillis(500);

    /** How long a timeout is remembered, so a service that holds an answer is not asked again at once. */
    public static final Duration TIMEOUT_MEMORY = Duration.ofSeconds(10);

    /** The most timeouts remembered at one time. */
    public static final int MEMORY_MAX = 256;

    private static final Logger LOG = LoggerFactory.getLogger(ArtRelay.class);

    private static final Pattern PATH = Pattern.compile("/sonos/(rooms|favourites)/([^/]*)");
    private static final Pattern QUERY = Pattern.compile("v=([0-9a-f]{16})");
    private static final Answer.NotFound NOT_FOUND = new Answer.NotFound();

    /** What a relay came to. */
    public sealed interface Answer permits Answer.Image, Answer.NotFound {

        /**
         * An image that passed every check.
         *
         * @param type what the bytes are
         * @param bytes the image, copied in and out
         * @param immutable whether the service's tag was the id asked for, so the browser may keep it for a day
         */
        record Image(ImageType type, byte[] bytes, boolean immutable) implements Answer {

            /**
             * Copies the bytes.
             *
             * @throws NullPointerException if the type or the bytes are null
             */
            public Image {
                Objects.requireNonNull(type, "type");
                bytes = Objects.requireNonNull(bytes, "bytes").clone();
            }

            @Override
            public byte[] bytes() {
                return bytes.clone();
            }

            /**
             * Gives the size of the image.
             *
             * @return how many bytes it is
             */
            public int size() {
                return bytes.length;
            }

            @Override
            public boolean equals(Object other) {
                return other instanceof Image image && type == image.type && immutable == image.immutable
                    && Arrays.equals(bytes, image.bytes);
            }

            @Override
            public int hashCode() {
                return Objects.hash(type, immutable, Arrays.hashCode(bytes));
            }

            @Override
            public String toString() {
                return "Image[type=" + type + ", bytes=" + bytes.length + ", immutable=" + immutable + "]";
            }
        }

        /** Nothing to show, for any reason; the reason is never told. */
        record NotFound() implements Answer {
        }
    }

    /** What the browser asked for, once checked. */
    private record Target(String kind, String key, String version) {

        String servicePath() {
            return "/v1/" + kind + "/" + key + "/art";
        }

        /**
         * The text that names the request for the memory of timeouts: it is only ever a map key, never logged. The
         * call to the service never carries the version, so a different one is the same call.
         */
        String memoryKey() {
            return kind + "/" + key;
        }

        static Optional<Target> parse(String pathInfo, String query) {
            if (pathInfo == null || query == null) {
                return Optional.empty();
            }
            Matcher path = PATH.matcher(pathInfo);
            Matcher version = QUERY.matcher(query);
            if (!path.matches() || !version.matches() || !Checks.key(path.group(2))) {
                return Optional.empty();
            }
            return Optional.of(new Target(path.group(1), path.group(2), version.group(1)));
        }
    }

    private final URI base;
    private final Sender exchange;
    private final Duration fetchDeadline;
    private final Duration slotWait;
    private final LongSupplier ticker;
    private final int memoryMax;
    private final Semaphore slotPermits = new Semaphore(SLOTS, true);
    private final Map<String, Long> timedOut;
    private final Object memoryLock = new Object();

    /**
     * Creates a relay.
     *
     * @param base sonos-service's base URL
     * @param http the HTTP client to send with
     * @param deadline how long one fetch may take, body included; {@link #DEADLINE} in the app
     * @param slotWait how long to wait for a slot; {@link #SLOT_WAIT} in the app
     * @param ticker the monotonic source the memory of timeouts is measured on, in nanoseconds
     */
    public ArtRelay(URI base, HttpClient http, Duration deadline, Duration slotWait, LongSupplier ticker) {
        this(base, http, deadline, slotWait, ticker, MEMORY_MAX);
    }

    /**
     * Creates a relay that remembers a different number of timeouts: for a test, which cannot wait out
     * {@link #MEMORY_MAX} timeouts.
     *
     * @param base sonos-service's base URL
     * @param http the HTTP client to send with
     * @param deadline how long one fetch may take, body included
     * @param slotWait how long to wait for a slot
     * @param ticker the monotonic source the memory of timeouts is measured on, in nanoseconds
     * @param memoryMax the most timeouts remembered at one time
     */
    ArtRelay(URI base, HttpClient http, Duration deadline, Duration slotWait, LongSupplier ticker, int memoryMax) {
        this(base, new DeadlineExchange(http, MAX_BODY_BYTES)::send, deadline, slotWait, ticker, memoryMax);
    }

    /** What sends the request to the service and says how it went: a seam, so a test can script the outcome. */
    @FunctionalInterface
    interface Sender {

        Exchange send(HttpRequest.Builder request, Duration deadline) throws InterruptedException;
    }

    /**
     * Creates a relay whose exchange is scripted: for a test of what the relay does with each outcome.
     *
     * @param base the service's base URL
     * @param exchange what sends the request
     * @param deadline how long one fetch may take
     * @param slotWait how long to wait for a slot
     * @param ticker the monotonic source the memory of timeouts is measured on, in nanoseconds
     * @param memoryMax the most timeouts remembered at one time
     */
    ArtRelay(URI base, Sender exchange, Duration deadline, Duration slotWait, LongSupplier ticker, int memoryMax) {
        this(base, exchange, deadline, slotWait, ticker, memoryMax, new ConcurrentHashMap<>());
    }

    /**
     * Creates a relay whose memory of timeouts is the map given: a seam for a test that must hold a thread between
     * the size check and the put, to prove the lock around them. The map must be safe for concurrent use.
     *
     * @param base the service's base URL
     * @param exchange what sends the request
     * @param deadline how long one fetch may take
     * @param slotWait how long to wait for a slot
     * @param ticker the monotonic source the memory of timeouts is measured on, in nanoseconds
     * @param memoryMax the most timeouts remembered at one time
     * @param memory where the timeouts are remembered
     */
    ArtRelay(URI base, Sender exchange, Duration deadline, Duration slotWait, LongSupplier ticker, int memoryMax,
            Map<String, Long> memory) {
        this.timedOut = memory;
        this.base = base;
        this.exchange = exchange;
        this.fetchDeadline = deadline;
        this.slotWait = slotWait;
        this.ticker = ticker;
        this.memoryMax = memoryMax;
    }

    /**
     * Relays one image.
     *
     * @param pathInfo the path below {@code /art}, such as {@code /sonos/rooms/lounge}; may be null
     * @param query the raw query string, such as {@code v=0123456789abcdef}; may be null
     * @return the image, or {@link Answer.NotFound}; nothing that goes wrong, an unexpected exception included, comes
     *     out as anything else
     */
    public Answer relay(String pathInfo, String query) {
        try {
            return relayChecked(pathInfo, query);
        } catch (RuntimeException e) {
            // A defect or a misconfiguration, so it is worth a line at the default level: the class of the exception
            // only, never its message or stack, which may hold the URI and so the id.
            LOG.warn("Art not relayed: error ({})", e.getClass().getName());
            return NOT_FOUND;
        }
    }

    /**
     * Says how many relays are waiting for a slot: for a test to know a relay is waiting, without a sleep.
     *
     * @return the number of relays waiting
     */
    int waiting() {
        return slotPermits.getQueueLength();
    }

    /**
     * Says how many timeouts are remembered: for a test of the bound.
     *
     * @return the number of timeouts remembered, expired ones not yet dropped included
     */
    int memorySize() {
        return timedOut.size();
    }

    private Answer relayChecked(String pathInfo, String query) {
        Optional<Target> checked = Target.parse(pathInfo, query);
        if (checked.isEmpty()) {
            return refused("input");
        }
        Target target = checked.get();
        if (remembered(target)) {
            return refused("timeout-memory");
        }
        try {
            if (!slotPermits.tryAcquire(slotWait.toNanos(), TimeUnit.NANOSECONDS)) {
                return refused("busy");
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refused("interrupted");
        }
        try {
            return fetch(target);
        } finally {
            slotPermits.release();
        }
    }

    private Answer fetch(Target target) {
        HttpRequest.Builder request = HttpRequest.newBuilder(base.resolve(target.servicePath())).GET()
            .header("X-Client-Id", AdminSettings.CLIENT_ID).header("Accept", "image/jpeg, image/png");
        Exchange outcome;
        try {
            outcome = exchange.send(request, fetchDeadline);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return refused("interrupted");
        }
        return switch (outcome) {
            case Exchange.Answered answered -> checked(answered, target);
            case Exchange.TooLarge _ -> refused("too-large");
            case Exchange.TimedOut _ -> {
                remember(target);
                yield refused("timeout");
            }
            case Exchange.Failed _ -> refused("unreachable");
        };
    }

    private Answer checked(Exchange.Answered answered, Target target) {
        if (answered.status() != 200) {
            return refused("status");
        }
        byte[] body = answered.body();
        Optional<ImageType> claimed = answered.headers().firstValue("Content-Type")
            .flatMap(ImageType::fromContentType);
        Optional<ImageType.Image> found = ImageType.inspect(body);
        if (claimed.isEmpty() || found.isEmpty() || found.get().type() != claimed.get()) {
            return refused("content");
        }
        boolean current = answered.headers().firstValue("ETag").filter(("\"" + target.version() + "\"")::equals)
            .isPresent();
        return new Answer.Image(claimed.get(), body, current);
    }

    private static Answer refused(String reason) {
        LOG.debug("Art not relayed: {}", reason);
        return NOT_FOUND;
    }

    private boolean remembered(Target target) {
        Long until = timedOut.get(target.memoryKey());
        if (until == null) {
            return false;
        }
        if (ticker.getAsLong() - until < 0) {
            return true;
        }
        timedOut.remove(target.memoryKey(), until);
        return false;
    }

    private void remember(Target target) {
        long now = ticker.getAsLong();
        synchronized (memoryLock) {
            if (timedOut.size() >= memoryMax) {
                timedOut.values().removeIf(until -> now - until >= 0);
            }
            if (timedOut.size() < memoryMax || timedOut.containsKey(target.memoryKey())) {
                timedOut.put(target.memoryKey(), now + TIMEOUT_MEMORY.toNanos());
            }
        }
    }
}
