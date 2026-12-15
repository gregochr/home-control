package org.gregochr.home.sonos.upnp.link;

import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Optional;
import java.util.function.Function;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SonosCalls;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;

/**
 * Builds a {@link HouseholdFinder} for a test. The defaults are: no SSDP or mDNS claims, no seeds, every address
 * accepted, the system ticker, {@link TestPatience#SOCKET} to confirm, each household asked over TCP through the
 * calls, and no player check.
 */
final class FinderBuilder {

    private Supplier<List<SsdpReplies.Found>> ssdp = List::of;
    private Supplier<List<SsdpReplies.Found>> mdns = List::of;
    private SonosCalls calls;
    private List<InetSocketAddress> seeds = List.of();
    private SpeakerEndpointPolicy policy = address -> true;
    private LongSupplier ticker = Ticker.system();
    private Duration confirmTimeout = TestPatience.SOCKET;
    private Function<InetSocketAddress, Optional<String>> householdOf;
    private PlayerCheck playerCheck = PlayerCheck.NONE;
    private boolean playersOverTcp;

    private FinderBuilder() {
    }

    /**
     * Starts a builder.
     *
     * @param calls the speaker calls the seeds are probed with, and a claim's household is asked through unless
     *     {@link #householdOf} says otherwise
     * @return the builder
     */
    static FinderBuilder over(SonosCalls calls) {
        FinderBuilder builder = new FinderBuilder();
        builder.calls = calls;
        return builder;
    }

    /** Sets the SSDP round. */
    FinderBuilder ssdp(Supplier<List<SsdpReplies.Found>> round) {
        this.ssdp = round;
        return this;
    }

    /** Sets the SSDP round to a search. */
    FinderBuilder ssdp(SsdpSearch search) {
        this.ssdp = () -> search.search().found();
        return this;
    }

    /** Sets the mDNS round. */
    FinderBuilder mdns(Supplier<List<SsdpReplies.Found>> round) {
        this.mdns = round;
        return this;
    }

    /** Sets the seeds. */
    FinderBuilder seeds(List<InetSocketAddress> addresses) {
        this.seeds = addresses;
        return this;
    }

    /** Sets which addresses a speaker may have. */
    FinderBuilder policy(SpeakerEndpointPolicy accepted) {
        this.policy = accepted;
        return this;
    }

    /** Sets the ticker. */
    FinderBuilder ticker(LongSupplier source) {
        this.ticker = source;
        return this;
    }

    /** Sets the confirm budget. */
    FinderBuilder confirmTimeout(Duration timeout) {
        this.confirmTimeout = timeout;
        return this;
    }

    /** Answers each claim's household from {@code answers} instead of over TCP. */
    FinderBuilder householdOf(Function<InetSocketAddress, Optional<String>> answers) {
        this.householdOf = answers;
        return this;
    }

    /** Checks the player of each mDNS claim with {@code playerOf}. */
    FinderBuilder players(Function<InetSocketAddress, Optional<PlayerId>> playerOf) {
        if (playersOverTcp) {
            throw new IllegalStateException("The players are already checked over TCP");
        }
        this.playerCheck = PlayerCheck.asking(playerOf);
        return this;
    }

    /** Checks the player of each mDNS claim over TCP, through the calls. */
    FinderBuilder playersOverTcp() {
        if (playerCheck != PlayerCheck.NONE) {
            throw new IllegalStateException("The players are already checked another way");
        }
        this.playersOverTcp = true;
        return this;
    }

    /**
     * Builds the finder. With the players and the households both asked over TCP it is built by
     * {@link HouseholdFinder#overTcp}, the way the service builds it.
     */
    HouseholdFinder build() {
        if (playersOverTcp && householdOf == null) {
            return HouseholdFinder.overTcp(ssdp, mdns, calls, seeds, policy, ticker, confirmTimeout);
        }
        Function<InetSocketAddress, Optional<String>> household = householdOf != null ? householdOf
            : HouseholdFinder.householdOverTcp(calls, ticker, confirmTimeout);
        PlayerCheck check = playersOverTcp
            ? PlayerCheck.asking(HouseholdFinder.playerOverTcp(calls, ticker, confirmTimeout)) : playerCheck;
        return new HouseholdFinder(ssdp, mdns, calls, seeds, policy, ticker, confirmTimeout, household, check);
    }
}
