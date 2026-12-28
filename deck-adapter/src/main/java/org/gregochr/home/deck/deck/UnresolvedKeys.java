package org.gregochr.home.deck.deck;

import java.time.Duration;
import java.util.EnumMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.function.Function;
import java.util.function.LongSupplier;

import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.Mirror;
import org.gregochr.home.deck.events.MusicHomeView;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.platform.core.time.Ticker;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Tracks the configured keys that a service's snapshot lacks (STEP-5, "Configuration"). A service that has just
 * started registers its rooms as discovery finds them, so a missing key is only <em>pending</em> until the service's
 * home resource has been online for the grace period; after that it is <em>unresolved</em>, and logged at WARN once
 * per epoch. The deck shows such a key as unknown; startup never fails because of it.
 */
public final class UnresolvedKeys {

    private static final Logger LOG = LoggerFactory.getLogger(UnresolvedKeys.class);

    private final Function<ServiceName, Mirror> mirrors;
    private final Function<ServiceName, List<String>> configured;
    private final LongSupplier ticker;
    private final long graceNanos;
    private final Map<ServiceName, Long> onlineSince = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, String> onlineEpoch = new EnumMap<>(ServiceName.class);
    private final Map<ServiceName, String> warnedEpoch = new EnumMap<>(ServiceName.class);

    /**
     * Creates the tracker.
     *
     * @param mirrors finds a service's mirror
     * @param configured lists the resource paths the deck relies on for a service
     * @param ticker the monotonic source the grace period is measured on
     * @param grace how long the home resource must have been online before a missing key counts as unresolved
     */
    public UnresolvedKeys(Function<ServiceName, Mirror> mirrors, Function<ServiceName, List<String>> configured,
            LongSupplier ticker, Duration grace) {
        this.mirrors = mirrors;
        this.configured = configured;
        this.ticker = ticker;
        this.graceNanos = Ticker.nanos(grace);
    }

    /**
     * Notes a change to a service's mirror: starts or stops the clock on the home resource being online, and
     * restarts it when the service has restarted (a new epoch), since it is discovering its rooms again.
     *
     * @param service the service whose mirror changed
     */
    public synchronized void observe(ServiceName service) {
        if (homeOnline(service)) {
            String epoch = mirrors.apply(service).epoch();
            long now = ticker.getAsLong();
            if (!Objects.equals(epoch, onlineEpoch.get(service))) {
                onlineEpoch.put(service, epoch);
                onlineSince.put(service, now);
            }
            onlineSince.putIfAbsent(service, now);
        } else {
            onlineSince.remove(service);
            onlineEpoch.remove(service);
        }
    }

    /**
     * Logs, once per epoch, the configured keys a service's state lacks, once its home resource has been online for
     * the grace period. Called every second or so.
     */
    public synchronized void evaluate() {
        for (ServiceName service : ServiceName.values()) {
            List<String> missing = missing(service);
            String epoch = mirrors.apply(service).epoch();
            if (!missing.isEmpty() && pastGrace(service) && epoch != null && !epoch.equals(warnedEpoch.get(service))) {
                warnedEpoch.put(service, epoch);
                LOG.warn("The {} service's state lacks {} configured key(s): {}", service.wire(), missing.size(),
                    missing);
            }
        }
    }

    /**
     * Counts the configured keys the state lacks while the service may still be discovering them.
     *
     * @param service the service
     * @return the count
     */
    public synchronized int pending(ServiceName service) {
        return pastGrace(service) ? 0 : missing(service).size();
    }

    /**
     * Counts the configured keys the state lacks although the service's home resource has been online for the
     * grace period.
     *
     * @param service the service
     * @return the count
     */
    public synchronized int unresolved(ServiceName service) {
        return pastGrace(service) ? missing(service).size() : 0;
    }

    /**
     * Both counts of a service from one judgement of the grace period and one look at the state, so a key is
     * never counted as pending and unresolved at once, as two separate calls could at the edge of the grace.
     *
     * @param service the service
     * @return the pending and the unresolved counts; at most one of them is not zero
     */
    public synchronized Counts read(ServiceName service) {
        int count = missing(service).size();
        return pastGrace(service) ? new Counts(0, count) : new Counts(count, 0);
    }

    /**
     * The keys a service's state lacks.
     *
     * @param pending those that may still be discovered
     * @param unresolved those that are still missing after the grace period
     */
    public record Counts(int pending, int unresolved) {
    }

    private boolean pastGrace(ServiceName service) {
        Long since = onlineSince.get(service);
        return since != null && ticker.getAsLong() - since >= graceNanos;
    }

    private List<String> missing(ServiceName service) {
        Map<String, View> views = mirrors.apply(service).views();
        return configured.apply(service).stream().filter(path -> !views.containsKey(path)).toList();
    }

    private boolean homeOnline(ServiceName service) {
        View home = mirrors.apply(service).views().get(switch (service) {
            case HUE -> "bridge/home";
            case SONOS -> "household/home";
            case MUSIC -> "library/home";
        });
        return switch (home) {
            case HueHomeView hue -> Boolean.TRUE.equals(hue.online());
            case SonosHomeView sonos -> Boolean.TRUE.equals(sonos.online());
            case MusicHomeView music -> Boolean.TRUE.equals(music.online());
            case null, default -> false;
        };
    }
}
