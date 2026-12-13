package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One mDNS search round (ADR-0031): the query for {@code _sonos._tcp.local} sent {@code sends} times, {@code interval}
 * apart, with responses collected until {@code window} after the first send. Time is read from the monotonic ticker
 * and waited on through the {@link MdnsChannel}, so a test drives both by hand. The channel is opened for the round
 * and closed at its end, so what the LAN multicast between rounds is never read.
 *
 * <p>The socket hears every mDNS packet on the LAN, so packets are sorted cheaply before anything is parsed, and
 * counted in separate buckets. <em>Ignored</em> is a packet that did not come from port 5353, is not a response, has
 * no {@code _sonos} label, or arrived once {@value #MAX_PARSED} candidates had been parsed. A candidate from outside
 * the interface's network is <em>dropped</em> as {@link MdnsRejection#OFF_LINK} without being parsed; the others are
 * <em>parsed</em>, and each ends in one claim or one rejection. A round reads at most {@value #MAX_READ} packets and
 * parses at most {@value #MAX_PARSED}, and a packet gives at most one claim, so it keeps at most {@value #MAX_PARSED}
 * distinct claims, as SSDP does. A claim is only a claim: {@link HouseholdFinder} confirms each
 * with a TCP {@code GetHouseholdID}, exactly as it does an SSDP one.
 *
 * <p>Nothing a packet held is logged at any level: no instance name, player or household id, host name, TXT value
 * or address, the source included.
 */
final class MdnsSearch {

    /**
     * What a round found.
     *
     * @param found the distinct claims that passed every check, in the order they arrived
     * @param read how many datagrams the round read
     * @param ignored how many of them were sorted out without being parsed
     * @param parsed how many were parsed
     * @param rejected how many packets were dropped for each reason: counted, never logged with anything the
     *     packet said; a reason that dropped none is absent
     */
    record Round(List<SsdpReplies.Found> found, int read, int ignored, int parsed,
                 Map<MdnsRejection, Integer> rejected) {

        /**
         * Copies the claims and the counts.
         *
         * @throws NullPointerException if a part is null
         */
        Round {
            found = List.copyOf(found);
            EnumMap<MdnsRejection, Integer> copy = new EnumMap<>(MdnsRejection.class);
            copy.putAll(rejected);
            rejected = Collections.unmodifiableMap(copy);
        }

        /**
         * How many packets failed a check, whatever the reason.
         *
         * @return the total of {@link #rejected()}
         */
        int dropped() {
            return rejected.values().stream().mapToInt(Integer::intValue).sum();
        }

        @Override
        public String toString() {
            return "Round[found=" + found.size() + ", read=" + read + "]";
        }
    }

    /**
     * What a parsed packet came to: one claim, or the one check it failed.
     *
     * @param claim the claim, or null if a check failed
     * @param rejection the first check that failed, or null if none did
     */
    record Verdict(SsdpReplies.Found claim, MdnsRejection rejection) {

        static Verdict rejected(MdnsRejection reason) {
            return new Verdict(null, reason);
        }

        @Override
        public String toString() {
            return "Verdict[" + (rejection == null ? "claim" : rejection) + "]";
        }
    }

    /** What a round has counted and kept so far. */
    private static final class Tally {

        private final Set<SsdpReplies.Found> found = new LinkedHashSet<>();
        private final Map<MdnsRejection, Integer> rejected = new EnumMap<>(MdnsRejection.class);
        private int read;
        private int ignored;
        private int parsed;

        void reject(MdnsRejection reason) {
            rejected.merge(reason, 1, Integer::sum);
        }

        /** Keeps an accepted claim or counts the reason a packet was dropped. */
        void apply(Verdict verdict) {
            if (verdict.rejection() != null) {
                reject(verdict.rejection());
            } else {
                found.add(verdict.claim());
            }
        }

        Round round() {
            return new Round(List.copyOf(found), read, ignored, parsed, rejected);
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(MdnsSearch.class);
    private static final int SOURCE_PORT = 5353;
    private static final int MAX_READ = 1_024;
    private static final int MAX_PARSED = 64;

    private final MdnsChannelFactory channels;
    private final LongSupplier ticker;
    private final SpeakerEndpointPolicy policy;
    private final int sends;
    private final Duration interval;
    private final Duration window;
    private final AtomicBoolean unavailable = new AtomicBoolean();

    /**
     * Creates a search.
     *
     * @param channels opens the channel of a round, or a fake
     * @param ticker the monotonic source the window and the send times are measured on
     * @param policy which addresses and ports a response may name
     * @param sends how many queries to send (3)
     * @param interval the time between two sends (1 s, as a responder does not repeat a record within a second)
     * @param window how long after the first send responses are collected (3.5 s)
     */
    MdnsSearch(MdnsChannelFactory channels, LongSupplier ticker, SpeakerEndpointPolicy policy, int sends,
               Duration interval, Duration window) {
        this.channels = channels;
        this.ticker = ticker;
        this.policy = policy;
        this.sends = sends;
        this.interval = interval;
        this.window = window;
    }

    /**
     * Runs one round. If the channel cannot be opened the round is empty, and one WARN says so when that begins (and
     * one INFO when a later round opens again). A socket failure during the round ends it with what it has, logged
     * by class only.
     *
     * @return the claims that passed, and the counts of everything else
     */
    Round search() {
        Tally tally = new Tally();
        Optional<MdnsChannel> opened = open();
        if (opened.isEmpty()) {
            return tally.round();
        }
        try (MdnsChannel channel = opened.get()) {
            collect(channel, tally);
        }
        Round round = tally.round();
        logCounts(round);
        return round;
    }

    private Optional<MdnsChannel> open() {
        try {
            MdnsChannel channel = channels.open();
            if (unavailable.getAndSet(false)) {
                LOG.info("mDNS search available again");
            }
            return Optional.of(channel);
        } catch (IOException | RuntimeException e) {
            if (!unavailable.getAndSet(true)) {
                LOG.warn("mDNS search unavailable: {}", e.getClass().getSimpleName());
            }
            return Optional.empty();
        }
    }

    private void collect(MdnsChannel channel, Tally tally) {
        long first = ticker.getAsLong();
        long windowNanos = Ticker.nanos(window);
        long intervalNanos = Ticker.nanos(interval);
        Deadline end = Deadline.at(ticker, first + windowNanos);
        try {
            channel.sendQuery();
            int sent = 1;
            long sendOffset = intervalNanos;
            while (!end.hasPassed() && tally.read < MAX_READ) {
                boolean sendDue = sent < sends && sendOffset < windowNanos;
                Deadline nextSend = Deadline.at(ticker, first + sendOffset);
                Optional<MdnsChannel.Packet> packet = channel.receive(sendDue ? nextSend : end);
                if (packet.isPresent()) {
                    tally.read++;
                    sort(packet.get(), channel.network(), tally);
                }
                if (sendDue && nextSend.hasPassed() && !end.hasPassed()) {
                    channel.sendQuery();
                    sent++;
                    sendOffset += intervalNanos;
                }
            }
        } catch (IOException e) {
            LOG.warn("An mDNS search failed: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
    }

    /** Sorts a packet cheaply before any of it is parsed, then parses a candidate within the round's budget. */
    private void sort(MdnsChannel.Packet packet, AdvertisedSubnet.Prefix network, Tally tally) {
        byte[] bytes = packet.bytes();
        InetSocketAddress source = packet.source();
        if (source.getPort() != SOURCE_PORT || !MdnsMessages.worthParsing(bytes)) {
            tally.ignored++;
        } else if (!network.contains(source.getAddress())) {
            tally.reject(MdnsRejection.OFF_LINK);
        } else if (tally.parsed >= MAX_PARSED) {
            tally.ignored++;
        } else {
            tally.parsed++;
            tally.apply(verdict(bytes, source));
        }
    }

    /** One packet can never end the round: whatever it does to the reader, it is dropped and counted. */
    private Verdict verdict(byte[] bytes, InetSocketAddress source) {
        try {
            return judge(MdnsMessages.parse(bytes), source);
        } catch (RuntimeException e) {
            LOG.warn("An mDNS packet could not be read and was dropped: {}", e.getClass().getSimpleName());
            return Verdict.rejected(MdnsRejection.UNREADABLE);
        }
    }

    /** Turns what a packet announced into a claim, or names the check that failed, in the order SSDP's are made. */
    /** Maps each location check to the rejection of the same name; a new check will not compile until it is here. */
    static MdnsRejection rejectionOf(LocationRules.Failure failure) {
        return switch (failure) {
            case LOCATION_MISSING -> MdnsRejection.LOCATION_MISSING;
            case LOCATION_SCHEME -> MdnsRejection.LOCATION_SCHEME;
            case LOCATION_HOST -> MdnsRejection.LOCATION_HOST;
            case LOCATION_PORT_FORM -> MdnsRejection.LOCATION_PORT_FORM;
            case LOCATION_PATH -> MdnsRejection.LOCATION_PATH;
            case SOURCE -> MdnsRejection.SOURCE;
            case PORT -> MdnsRejection.PORT;
            case ENDPOINT -> MdnsRejection.ENDPOINT;
        };
    }

    private Verdict judge(MdnsMessages.Outcome outcome, InetSocketAddress source) {
        if (!(outcome instanceof MdnsMessages.Outcome.Parsed parsed)) {
            return Verdict.rejected(((MdnsMessages.Outcome.Rejected) outcome).reason());
        }
        MdnsMessages.Service service = parsed.service();
        LocationRules.Located location = LocationRules.locate(service.location(), source.getAddress(), policy);
        if (location.address() == null) {
            return Verdict.rejected(rejectionOf(location.failed()));
        }
        if (!LocationRules.validHousehold(service.household())) {
            return Verdict.rejected(MdnsRejection.HOUSEHOLD);
        }
        Optional<PlayerId> id = PlayerId.parse(service.uuid());
        if (id.isEmpty() || !service.instance().startsWith(service.uuid() + "@")) {
            return Verdict.rejected(MdnsRejection.ID);
        }
        return new Verdict(new SsdpReplies.Found(id.get(), service.household(), location.address()), null);
    }

    /**
     * One line per round, with counts and reason names and nothing a packet said: INFO when the round found no
     * speaker (the case worth seeing without turning debug on), DEBUG otherwise.
     */
    private static void logCounts(Round round) {
        if (round.found().isEmpty()) {
            LOG.info("mDNS round found no speaker read={} ignored={} parsed={} dropped={} reasons={}", round.read(),
                round.ignored(), round.parsed(), round.dropped(), round.rejected());
        } else {
            LOG.debug("mDNS round found={} read={} ignored={} parsed={} dropped={} reasons={}", round.found().size(),
                round.read(), round.ignored(), round.parsed(), round.dropped(), round.rejected());
        }
    }
}
