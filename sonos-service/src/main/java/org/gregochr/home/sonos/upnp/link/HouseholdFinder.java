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
import java.util.concurrent.ThreadFactory;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Predicate;
import java.util.function.Supplier;
import java.util.stream.Collectors;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.LinkThreads;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.DeviceDescription;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.slf4j.MDC;

/**
 * Finds speakers and confirms their households over TCP (PLAN 5.2, ADR-0031). SSDP and mDNS first, searched at once;
 * if they find nothing, each seed; if that finds nothing, the last known addresses. A speaker counts only once a
 * {@code GetHouseholdID} to its address answers, and an SSDP or mDNS claim only if the answer is the household it
 * claimed (and an mDNS claim only if the speaker also says it is the player it named): the claim is something
 * anyone on the LAN can send, and a spoofed second household would leave every room unresolved. An on-link impostor
 * that answers both questions correctly can still be chosen, which is why a claim at a seed or a last known
 * speaker's address is preferred to one that is not. "Finds nothing" means no wanted household: another household
 * that answers first does not stop the seeds and the last known speakers being tried.
 *
 * <p>The SSDP round and the mDNS round each run on their own virtual thread, started together and joined: neither
 * is ever cancelled or interrupted, and each ends at its own window. Every distinct claim of both is confirmed, all
 * at once, within one total budget of {@code confirmTimeout} (so a flood of claims naming dead hosts costs one
 * timeout, not one each); claims naming the same address are confirmed once. The results are kept by source, only
 * the first confirmed claim of each household is kept for each, and an SSDP claim is preferred to an mDNS one, so the
 * claim that bootstraps the topology read is an SSDP one whenever SSDP confirmed one.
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

    /** The claims each source made, before any is confirmed. */
    private record Claims(List<SsdpReplies.Found> ssdp, List<SsdpReplies.Found> mdns) {
    }

    /** The claims each source made that a speaker confirmed. */
    private record Confirmed(List<SsdpReplies.Found> ssdp, List<SsdpReplies.Found> mdns) {
    }

    private final Supplier<List<SsdpReplies.Found>> ssdp;
    private final Supplier<List<SsdpReplies.Found>> mdns;
    private final SonosCalls calls;
    private final List<InetSocketAddress> seeds;
    private final SpeakerEndpointPolicy policy;
    private final LongSupplier ticker;
    private final Duration confirmTimeout;
    private final Function<InetSocketAddress, Optional<String>> householdOf;
    private final Function<InetSocketAddress, Optional<PlayerId>> playerOf;

    /**
     * Creates a finder.
     *
     * @param ssdp runs one SSDP round and gives its claims
     * @param mdns runs one mDNS round and gives its claims (none at all when mDNS is off)
     * @param calls the speaker calls that confirm a claim
     * @param seeds the configured seed addresses
     * @param policy which addresses and ports a speaker may have
     * @param ticker the monotonic source the confirm deadlines are measured on
     * @param confirmTimeout the one budget all the confirming of a search shares
     */
    HouseholdFinder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                    SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout) {
        this(ssdp, mdns, calls, seeds, policy, ticker, confirmTimeout, null, true, null);
    }

    /**
     * For tests: as above, but asks each claim's address for its household through {@code householdOf}, not over TCP.
     * A null {@code householdOf} asks over TCP.
     *
     * @param ssdp runs one SSDP round and gives its claims
     * @param mdns runs one mDNS round and gives its claims
     * @param calls the speaker calls that confirm a claim
     * @param seeds the configured seed addresses
     * @param policy which addresses and ports a speaker may have
     * @param ticker the monotonic source the confirm deadlines are measured on
     * @param confirmTimeout the one budget all the confirming of a search shares
     * @param householdOf answers a claim's address with its household, or null to ask over TCP
     */
    HouseholdFinder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                    SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout,
                    Function<InetSocketAddress, Optional<String>> householdOf) {
        this(ssdp, mdns, calls, seeds, policy, ticker, confirmTimeout, householdOf, householdOf == null, null);
    }

    /**
     * For tests: as above, and also asks each mDNS claim's address which player it is through {@code playerOf}, so
     * that a claim of another player's id is refused. A null {@code playerOf} makes no such check.
     *
     * @param ssdp runs one SSDP round and gives its claims
     * @param mdns runs one mDNS round and gives its claims
     * @param calls the speaker calls that confirm a claim
     * @param seeds the configured seed addresses
     * @param policy which addresses and ports a speaker may have
     * @param ticker the monotonic source the confirm deadlines are measured on
     * @param confirmTimeout the one budget all the confirming of a search shares
     * @param householdOf answers a claim's address with its household, or null to ask over TCP
     * @param playerOf answers a claim's address with its player, or null to make no check
     */
    HouseholdFinder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                    SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout,
                    Function<InetSocketAddress, Optional<String>> householdOf,
                    Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        this(ssdp, mdns, calls, seeds, policy, ticker, confirmTimeout, householdOf, false, playerOf);
    }

    private HouseholdFinder(Supplier<List<SsdpReplies.Found>> ssdp, Supplier<List<SsdpReplies.Found>> mdns,
                            SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                            LongSupplier ticker, Duration confirmTimeout,
                            Function<InetSocketAddress, Optional<String>> householdOf, boolean checkPlayers,
                            Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        this.ssdp = ssdp;
        this.mdns = mdns;
        this.calls = calls;
        this.seeds = List.copyOf(seeds);
        this.policy = policy;
        this.ticker = ticker;
        this.confirmTimeout = confirmTimeout;
        this.householdOf = householdOf == null ? this::household : householdOf;
        if (playerOf == null && checkPlayers) {
            this.playerOf = this::playerAt;
        } else {
            this.playerOf = playerOf;
        }
    }

    /** Looks with SSDP only (mDNS off). */
    HouseholdFinder(SsdpSearch ssdp, SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout) {
        this(() -> ssdp.search().found(), List::of, calls, seeds, policy, ticker, confirmTimeout, null, false, null);
    }

    /** For tests: SSDP only, and asks each claim's address for its household through {@code householdOf}. */
    HouseholdFinder(SsdpSearch ssdp, SonosCalls calls, List<InetSocketAddress> seeds, SpeakerEndpointPolicy policy,
                    LongSupplier ticker, Duration confirmTimeout,
                    Function<InetSocketAddress, Optional<String>> householdOf) {
        this(() -> ssdp.search().found(), List::of, calls, seeds, policy, ticker, confirmTimeout, householdOf, false,
            null);
    }

    /**
     * Looks, stopping at the first way of looking that finds a wanted household. A household that SSDP or mDNS
     * confirms but that is not wanted (another household on the LAN answering first, or a pinned one not yet in the
     * answers) does not end the search: the seeds and then the last known addresses are tried too, and everything
     * confirmed on the way is returned, so the caller can still report the households it is ignoring.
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
     * SSDP or mDNS has found a wanted household. That is for a search that has nothing to go by (no pin, no household
     * chosen yet): the first household to answer would otherwise be chosen, and a neighbour's could answer before the
     * seeded one, which the caller can only tell apart if it sees both.
     *
     * @param lastKnown the addresses of the last topology's players
     * @param wanted says whether a confirmed household (a raw id) is one that may be followed
     * @param seedsToo whether to probe the seeds even when SSDP or mDNS found a wanted household
     * @return what was found, and how
     */
    Result find(Collection<InetSocketAddress> lastKnown, Predicate<String> wanted, boolean seedsToo) {
        Confirmed discovered = confirm(search(), lastKnown);
        boolean discoveredWanted = anyWanted(discovered.ssdp(), wanted) || anyWanted(discovered.mdns(), wanted);
        List<SsdpReplies.Found> probed = List.of();
        if (!discoveredWanted || seedsToo && !seeds.isEmpty()) {
            probed = probe(seeds);
            if (!discoveredWanted && !anyWanted(probed, wanted)) {
                probed = Stream.concat(probed.stream(), probe(lastKnown).stream()).toList();
            }
        }
        return new Result(methodOf(discovered, probed, wanted), onePerSpeaker(discovered, probed));
    }

    /**
     * Runs the SSDP round and the mDNS round at once, each on its own virtual thread, and waits for both. Neither
     * thread is interrupted or cancelled: each ends at its own window. A round that throws is logged by class only and
     * counts as no claims, so one source failing leaves the other's.
     */
    private Claims search() {
        AtomicReference<List<SsdpReplies.Found>> fromSsdp = new AtomicReference<>(List.of());
        AtomicReference<List<SsdpReplies.Found>> fromMdns = new AtomicReference<>(List.of());
        Map<String, String> context = MDC.getCopyOfContextMap();
        Thread ssdpRound = roundThread("sonos-ssdp-round").newThread(() -> run(ssdp, fromSsdp, "SSDP", context));
        Thread mdnsRound = roundThread("sonos-mdns-round").newThread(() -> run(mdns, fromMdns, "mDNS", context));
        ssdpRound.start();
        mdnsRound.start();
        joinWithoutGivingUp(ssdpRound, mdnsRound);
        return new Claims(fromSsdp.get(), fromMdns.get());
    }

    /** A virtual thread marked as a link thread, as the one the round ran on before it had its own. */
    private static ThreadFactory roundThread(String name) {
        return LinkThreads.marking(Thread.ofVirtual().name(name).factory());
    }

    private static void run(Supplier<List<SsdpReplies.Found>> round, AtomicReference<List<SsdpReplies.Found>> into,
                            String source, Map<String, String> context) {
        if (context != null) {
            MDC.setContextMap(context);
        }
        try {
            into.set(List.copyOf(round.get()));
        } catch (RuntimeException e) {
            LOG.warn("The {} search failed and found nothing: {}", source, e.getClass().getSimpleName());
        } finally {
            MDC.clear();
        }
    }

    /**
     * Waits for the threads however often this one is interrupted, and leaves the interrupt standing at the end for
     * the caller to see. A round is never cut short: it ends at its own window.
     */
    private static void joinWithoutGivingUp(Thread... threads) {
        boolean interrupted = false;
        for (Thread thread : threads) {
            while (thread.isAlive()) {
                try {
                    thread.join();
                } catch (InterruptedException e) {
                    interrupted = true;
                }
            }
        }
        if (interrupted) {
            Thread.currentThread().interrupt();
        }
    }

    /**
     * Merges what each source confirmed and what was probed, one entry per speaker (its id, from the UDN or USN). A
     * speaker reached at two addresses keeps the one SSDP heard it on, which is where it announced itself; failing
     * that the one mDNS heard it on; otherwise the one probed first (the seeds, in their order, before the last known
     * addresses).
     */
    private static List<SsdpReplies.Found> onePerSpeaker(Confirmed discovered, List<SsdpReplies.Found> probed) {
        Map<PlayerId, SsdpReplies.Found> byId = new LinkedHashMap<>();
        Stream.of(discovered.ssdp(), discovered.mdns(), probed).flatMap(List::stream)
            .forEach(found -> byId.putIfAbsent(found.id(), found));
        return List.copyOf(byId.values());
    }

    /**
     * How the speakers were found: SSDP if any SSDP claim confirmed a wanted household, else mDNS if any mDNS claim
     * did, else SEED if a probe did (or probing found speakers and neither search found any), else whichever search
     * confirmed a speaker of an unwanted household, else NONE.
     */
    private static Discovery methodOf(Confirmed discovered, List<SsdpReplies.Found> probed,
                                      Predicate<String> wanted) {
        if (anyWanted(discovered.ssdp(), wanted)) {
            return Discovery.SSDP;
        }
        if (anyWanted(discovered.mdns(), wanted)) {
            return Discovery.MDNS;
        }
        boolean nothingDiscovered = discovered.ssdp().isEmpty() && discovered.mdns().isEmpty();
        if (anyWanted(probed, wanted) || nothingDiscovered && !probed.isEmpty()) {
            return Discovery.SEED;
        }
        if (!discovered.ssdp().isEmpty()) {
            return Discovery.SSDP;
        }
        return discovered.mdns().isEmpty() ? Discovery.NONE : Discovery.MDNS;
    }

    private static boolean anyWanted(List<SsdpReplies.Found> found, Predicate<String> wanted) {
        return found.stream().anyMatch(claim -> wanted.test(claim.household()));
    }

    /** What an address said when asked: its household, and the player it is where that was asked for. */
    private record Answer(String household, PlayerId player) {
    }

    private Confirmed confirm(Claims claims, Collection<InetSocketAddress> lastKnown) {
        List<SsdpReplies.Found> all = Stream.concat(claims.ssdp().stream(), claims.mdns().stream()).toList();
        List<InetSocketAddress> addresses = all.stream().map(SsdpReplies.Found::address).distinct().toList();
        if (addresses.isEmpty()) {
            return new Confirmed(List.of(), List.of());
        }
        Set<InetSocketAddress> mdnsAddresses = claims.mdns().stream().map(SsdpReplies.Found::address)
            .collect(Collectors.toSet());
        Map<InetSocketAddress, Answer> answers = new HashMap<>();
        // invokeAll cancels (interrupts) whatever is still running at the timeout, so close() has nothing to wait for
        // beyond a task that ignores the interrupt; the household lookups are bounded by the client's own deadline.
        try (ExecutorService pool = Executors.newVirtualThreadPerTaskExecutor()) {
            List<Callable<Optional<Answer>>> asks = addresses.stream().<Callable<Optional<Answer>>>map(
                address -> () -> ask(address, mdnsAddresses.contains(address))).toList();
            List<Future<Optional<Answer>>> done = pool.invokeAll(asks, confirmTimeout.toMillis(),
                TimeUnit.MILLISECONDS);
            for (int i = 0; i < addresses.size(); i++) {
                InetSocketAddress address = addresses.get(i);
                if (done.get(i).state() == Future.State.SUCCESS) {
                    done.get(i).resultNow().ifPresent(answer -> answers.put(address, answer));
                }
            }
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new Confirmed(List.of(), List.of());
        }
        Set<InetSocketAddress> preferred = new HashSet<>(seeds);
        preferred.addAll(lastKnown);
        Confirmed confirmed = new Confirmed(firstConfirmedPerHousehold(claims.ssdp(), answers, false, preferred),
            firstConfirmedPerHousehold(claims.mdns(), answers, playerOf != null, preferred));
        logConfirmation(addresses.size(), answers, all, confirmed.ssdp().size() + confirmed.mdns().size());
        return confirmed;
    }

    /** Asks an address for its household and, when an mDNS claim named it, which player it is. */
    private Optional<Answer> ask(InetSocketAddress address, boolean claimedByMdns) {
        Optional<String> household = householdOf.apply(address);
        if (household.isEmpty()) {
            return Optional.empty();
        }
        PlayerId player = claimedByMdns && playerOf != null ? playerOf.apply(address).orElse(null) : null;
        return Optional.of(new Answer(household.get(), player));
    }

    /** One line per confirmation, with counts only: INFO if a search named speakers and none was confirmed. */
    private static void logConfirmation(int asked, Map<InetSocketAddress, Answer> answers,
                                        List<SsdpReplies.Found> claims, int confirmed) {
        long contradicted = claims.stream().filter(claim -> answers.containsKey(claim.address())
            && !claim.household().equals(answers.get(claim.address()).household())).count();
        if (confirmed == 0) {
            LOG.info("Discovery claims were not confirmed asked={} answered={} contradicted={}", asked,
                answers.size(), contradicted);
        } else {
            LOG.debug("Discovery claims confirmed={} asked={} answered={} contradicted={}", confirmed, asked,
                answers.size(), contradicted);
        }
    }

    /**
     * The first confirmed claim of each household, or the first of them whose address is a seed or a last known
     * speaker's, so an impostor that answers first cannot displace a speaker the service already knew. A claim is
     * confirmed when its address answers with the household it claimed and, with {@code checkPlayer}, as the player
     * it claimed.
     */
    private static List<SsdpReplies.Found> firstConfirmedPerHousehold(List<SsdpReplies.Found> claims,
                                                                      Map<InetSocketAddress, Answer> answers,
                                                                      boolean checkPlayer,
                                                                      Set<InetSocketAddress> preferred) {
        Map<String, SsdpReplies.Found> chosen = new LinkedHashMap<>();
        for (SsdpReplies.Found claim : claims) {
            Answer answer = answers.get(claim.address());
            boolean confirmed = answer != null && claim.household().equals(answer.household())
                && (!checkPlayer || claim.id().equals(answer.player()));
            if (confirmed) {
                chosen.merge(claim.household(), claim, (first, later) ->
                    !preferred.contains(first.address()) && preferred.contains(later.address()) ? later : first);
            }
        }
        return List.copyOf(chosen.values());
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
