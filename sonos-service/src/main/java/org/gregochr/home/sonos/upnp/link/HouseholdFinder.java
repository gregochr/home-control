package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Collection;
import java.util.HashMap;
import java.util.HashSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.Callable;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.TimeUnit;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.DeviceDescription;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * Finds speakers and confirms their households over TCP (PLAN 5.2). SSDP first; if that finds nothing, each seed;
 * if that finds nothing, the last known addresses. A speaker counts only once a {@code GetHouseholdID} to its
 * address answers, and an SSDP reply only if the answer is the household it claimed: the header is a claim anyone
 * on the LAN can send, and a spoofed second household would leave every room unresolved. "Finds nothing" means no
 * wanted household: another household that answers first does not stop the seeds and the last known speakers being
 * tried.
 *
 * <p>Every distinct SSDP claim is confirmed, all at once, within one total budget of {@code confirmTimeout} (so a
 * flood of claims naming dead hosts costs one timeout, not one each), and only the first confirmed claim of each
 * household is kept.
 */
final class HouseholdFinder {

    /**
     * What a search found.
     *
     * @param method how it was found
     * @param confirmed the speakers whose household was confirmed
     */
    record Result(Discovery method, List<SsdpReplies.Found> confirmed) {

        /**
         * Copies the speakers.
         *
         * @throws NullPointerException if a part is null
         */
        Result {
            confirmed = List.copyOf(confirmed);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(HouseholdFinder.class);
    private static final String UDN_PREFIX = "uuid:";

    private final SsdpSearch ssdp;
    private final SonosCalls calls;
    private final List<InetSocketAddress> seeds;
    private final SpeakerEndpointPolicy policy;
    private final LongSupplier ticker;
    private final Duration confirmTimeout;
    private final Function<InetSocketAddress, Optional<String>> householdOf;

    HouseholdFinder(SsdpSearch ssdp, SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout) {
        this.ssdp = ssdp;
        this.calls = calls;
        this.seeds = List.copyOf(seeds);
        this.policy = policy;
        this.ticker = ticker;
        this.confirmTimeout = confirmTimeout;
        this.householdOf = this::household;
    }

    /** For tests: asks each SSDP claim's address for its household through {@code householdOf}, not over TCP. */
    HouseholdFinder(SsdpSearch ssdp, SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout,
                    Function<InetSocketAddress, Optional<String>> householdOf) {
        this.ssdp = ssdp;
        this.calls = calls;
        this.seeds = List.copyOf(seeds);
        this.policy = policy;
        this.ticker = ticker;
        this.confirmTimeout = confirmTimeout;
        this.householdOf = householdOf;
    }

    /**
     * Looks, stopping at the first way of looking that finds a wanted household. A household that SSDP confirms but
     * that is not wanted (another household on the LAN answering first, or a pinned one not yet in the answers) does
     * not end the search: the seeds and then the last known addresses are tried too, and everything confirmed on the
     * way is returned, so the caller can still report the households it is ignoring.
     *
     * @param lastKnown the addresses of the last topology's players
     * @param wanted says whether a confirmed household (a raw id) is one that may be followed
     * @return what was found, and how
     */
    Result find(Collection<InetSocketAddress> lastKnown, Predicate<String> wanted) {
        return find(lastKnown, wanted, false);
    }

    /**
     * As {@link #find(Collection, Predicate)}, but with {@code seedsToo} the configured seeds are probed even when
     * SSDP has found a wanted household. That is for a search that has nothing to go by (no pin, no household chosen
     * yet): the first household to answer SSDP would otherwise be chosen, and a neighbour's could answer before the
     * seeded one, which the caller can only tell apart if it sees both.
     *
     * @param lastKnown the addresses of the last topology's players
     * @param wanted says whether a confirmed household (a raw id) is one that may be followed
     * @param seedsToo whether to probe the seeds even when SSDP found a wanted household
     * @return what was found, and how
     */
    Result find(Collection<InetSocketAddress> lastKnown, Predicate<String> wanted, boolean seedsToo) {
        List<SsdpReplies.Found> ssdpFound = confirm(ssdp.search().found());
        boolean ssdpWanted = anyWanted(ssdpFound, wanted);
        if (ssdpWanted && !(seedsToo && !seeds.isEmpty())) {
            return new Result(Discovery.SSDP, ssdpFound);
        }
        List<SsdpReplies.Found> probed = probe(seeds);
        if (!ssdpWanted && !anyWanted(probed, wanted)) {
            probed = Stream.concat(probed.stream(), probe(lastKnown).stream()).toList();
        }
        return new Result(methodOf(ssdpFound, probed, wanted), onePerSpeaker(ssdpFound, probed));
    }

    /**
     * Merges what SSDP confirmed and what was probed, one entry per speaker (its id, from the UDN or USN). A speaker
     * reached at two addresses keeps the one SSDP heard it on, which is where it announced itself; otherwise the one
     * probed first (the seeds, in their order, before the last known addresses).
     */
    private static List<SsdpReplies.Found> onePerSpeaker(List<SsdpReplies.Found> ssdpFound,
                                                         List<SsdpReplies.Found> probed) {
        Map<PlayerId, SsdpReplies.Found> byId = new LinkedHashMap<>();
        Stream.concat(ssdpFound.stream(), probed.stream()).forEach(found -> byId.putIfAbsent(found.id(), found));
        return List.copyOf(byId.values());
    }

    private static Discovery methodOf(List<SsdpReplies.Found> ssdpFound, List<SsdpReplies.Found> probed,
                                      Predicate<String> wanted) {
        if (anyWanted(ssdpFound, wanted)) {
            return Discovery.SSDP;
        }
        if (anyWanted(probed, wanted) || ssdpFound.isEmpty() && !probed.isEmpty()) {
            return Discovery.SEED;
        }
        return ssdpFound.isEmpty() ? Discovery.NONE : Discovery.SSDP;
    }

    private static boolean anyWanted(List<SsdpReplies.Found> found, Predicate<String> wanted) {
        return found.stream().anyMatch(claim -> wanted.test(claim.household()));
    }

    private List<SsdpReplies.Found> confirm(List<SsdpReplies.Found> claims) {
        List<InetSocketAddress> addresses = claims.stream().map(SsdpReplies.Found::address).distinct().toList();
        if (addresses.isEmpty()) {
            return List.of();
        }
        Map<InetSocketAddress, String> answers = new HashMap<>();
        // invokeAll cancels (interrupts) whatever is still running at the timeout, so close() has nothing to wait for
        // beyond a task that ignores the interrupt; the household lookups are bounded by the client's own deadline.
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Optional<String>>> asks = addresses.stream()
                .<Callable<Optional<String>>>map(address -> () -> householdOf.apply(address)).toList();
            List<Future<Optional<String>>> done = pool.invokeAll(asks, confirmTimeout.toMillis(),
                TimeUnit.MILLISECONDS);
            for (int i = 0; i < addresses.size(); i++) {
                InetSocketAddress address = addresses.get(i);
                if (done.get(i).state() == Future.State.SUCCESS) {
                    done.get(i).resultNow().ifPresent(household -> answers.put(address, household));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return List.of();
        }
        List<SsdpReplies.Found> confirmed = firstConfirmedPerHousehold(claims, answers);
        logConfirmation(addresses.size(), answers, claims, confirmed);
        return confirmed;
    }

    /** One line per confirmation, with counts only: INFO if SSDP named speakers and none was confirmed. */
    private static void logConfirmation(int asked, Map<InetSocketAddress, String> answers,
                                        List<SsdpReplies.Found> claims, List<SsdpReplies.Found> confirmed) {
        long contradicted = claims.stream().filter(claim -> answers.containsKey(claim.address())
            && !claim.household().equals(answers.get(claim.address()))).count();
        if (confirmed.isEmpty()) {
            LOG.info("SSDP claims were not confirmed asked={} answered={} contradicted={}", asked, answers.size(),
                contradicted);
        } else {
            LOG.debug("SSDP claims confirmed={} asked={} answered={} contradicted={}", confirmed.size(), asked,
                answers.size(), contradicted);
        }
    }

    private static List<SsdpReplies.Found> firstConfirmedPerHousehold(List<SsdpReplies.Found> claims,
                                                                      Map<InetSocketAddress, String> answers) {
        Set<String> seen = new HashSet<>();
        List<SsdpReplies.Found> confirmed = new ArrayList<>();
        for (SsdpReplies.Found claim : claims) {
            if (claim.household().equals(answers.get(claim.address())) && seen.add(claim.household())) {
                confirmed.add(claim);
            }
        }
        return confirmed;
    }

    private List<SsdpReplies.Found> probe(Collection<InetSocketAddress> addresses) {
        List<SsdpReplies.Found> found = new ArrayList<>();
        for (InetSocketAddress address : addresses) {
            if (!policy.accepts(address)) {
                continue;
            }
            Optional<String> household = household(address);
            Optional<PlayerId> id = household.isPresent() ? playerAt(address) : Optional.empty();
            if (id.isPresent()) {
                found.add(new SsdpReplies.Found(id.get(), household.get(), address));
            }
        }
        return found;
    }

    private Optional<String> household(InetSocketAddress address) {
        return calls.householdId(address, deadline()) instanceof CallResult.Ok<String> ok
            ? Optional.of(ok.value()) : Optional.empty();
    }

    private Optional<PlayerId> playerAt(InetSocketAddress address) {
        if (calls.deviceDescription(address, deadline()) instanceof CallResult.Ok<DeviceDescription> ok
            && ok.value().udn().startsWith(UDN_PREFIX)) {
            return PlayerId.parse(ok.value().udn().substring(UDN_PREFIX.length()));
        }
        return Optional.empty();
    }

    private Deadline deadline() {
        return Deadline.after(ticker, confirmTimeout);
    }
}
