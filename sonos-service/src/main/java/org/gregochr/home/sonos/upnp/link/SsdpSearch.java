package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.Collections;
import java.util.EnumMap;
import java.util.LinkedHashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.LongSupplier;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.platform.core.time.Ticker;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One SSDP search round (PLAN 5.2): an M-SEARCH for {@code ZonePlayer:1} sent {@code sends} times, {@code interval}
 * apart, with replies collected until {@code window} after the first send. Time is read from the monotonic ticker and
 * waited on through the {@link SsdpChannel}, so a test drives both by hand and a step of the wall clock changes
 * nothing.
 *
 * <p>A reply is only a claim anyone on the LAN can send, so nothing here lets one claim replace another: every
 * distinct (player, household, address) is kept, so a forged reply cannot displace the genuine one. The round is
 * bounded by the number of datagrams it reads ({@value #MAX_DATAGRAMS}) and the distinct claims it keeps
 * ({@value #MAX_CLAIMS}).
 */
public final class SsdpSearch {

    /**
     * What a round found.
     *
     * @param found the distinct claims that passed {@link SsdpReplies}, in the order they arrived
     * @param read how many datagrams the round read
     * @param rejected how many datagrams were dropped for each reason: counted, never logged; a reason that dropped
     *     none is absent
     */
    public record Round(List<SsdpReplies.Found> found, int read, Map<SsdpReplies.Rejection, Integer> rejected) {

        /**
         * Copies the replies and the counts.
         *
         * @throws NullPointerException if a part is null
         */
        public Round {
            found = List.copyOf(found);
            EnumMap<SsdpReplies.Rejection, Integer> copy = new EnumMap<>(SsdpReplies.Rejection.class);
            copy.putAll(rejected);
            rejected = Collections.unmodifiableMap(copy);
        }

        /**
         * How many datagrams failed a check, whatever the reason.
         *
         * @return the total of {@link #rejected()}
         */
        public int dropped() {
            return rejected.values().stream().mapToInt(Integer::intValue).sum();
        }
    }

    private static final Logger LOG = LoggerFactory.getLogger(SsdpSearch.class);
    private static final byte[] M_SEARCH = ("M-SEARCH * HTTP/1.1\r\nHOST: 239.255.255.250:1900\r\n"
        + "MAN: \"ssdp:discover\"\r\nMX: 2\r\nST: urn:schemas-upnp-org:device:ZonePlayer:1\r\n\r\n")
        .getBytes(StandardCharsets.US_ASCII);
    private static final int MAX_DATAGRAMS = 256;
    private static final int MAX_CLAIMS = 64;

    private final SsdpChannel channel;
    private final LongSupplier ticker;
    private final SpeakerEndpointPolicy policy;
    private final int sends;
    private final Duration interval;
    private final Duration window;

    /**
     * Creates a search.
     *
     * @param channel the multicast socket, or a fake
     * @param ticker the monotonic source the window and the send times are measured on
     * @param policy which addresses and ports a reply may name
     * @param sends how many M-SEARCHes to send (3)
     * @param interval the time between two sends (500 ms)
     * @param window how long after the first send replies are collected (3.5 s)
     */
    public SsdpSearch(SsdpChannel channel, LongSupplier ticker, SpeakerEndpointPolicy policy, int sends,
                      Duration interval, Duration window) {
        this.channel = channel;
        this.ticker = ticker;
        this.policy = policy;
        this.sends = sends;
        this.interval = interval;
        this.window = window;
    }

    /** One datagram can never end the round: whatever it does to the parser, it is dropped and counted. */
    private SsdpReplies.Outcome readOrDrop(SsdpChannel.Packet packet) {
        try {
            return SsdpReplies.read(packet.text(), packet.source(), policy);
        } catch (RuntimeException e) {
            LOG.warn("An SSDP reply could not be read and was dropped: {}", e.getClass().getSimpleName());
            return new SsdpReplies.Outcome.Rejected(SsdpReplies.Rejection.UNREADABLE);
        }
    }

    /** Keeps an accepted claim (up to the cap) or counts the reason a reply was dropped. */
    private static void tally(SsdpReplies.Outcome outcome, Set<SsdpReplies.Found> found,
                              Map<SsdpReplies.Rejection, Integer> rejected) {
        if (outcome instanceof SsdpReplies.Outcome.Rejected rejection) {
            rejected.merge(rejection.reason(), 1, Integer::sum);
        } else if (found.size() < MAX_CLAIMS) {
            found.add(((SsdpReplies.Outcome.Accepted) outcome).found());
        }
    }

    /**
     * One line per round that dropped anything, with the count for each reason and nothing a reply said. It is INFO
     * when the round found no speaker (the case worth seeing without turning debug on) and DEBUG otherwise.
     */
    private static void logDrops(Round round) {
        if (round.rejected().isEmpty()) {
            return;
        }
        if (round.found().isEmpty()) {
            LOG.info("SSDP round found no speaker read={} dropped={} reasons={}", round.read(), round.dropped(),
                round.rejected());
        } else {
            LOG.debug("SSDP round dropped some replies read={} dropped={} reasons={}", round.read(),
                round.dropped(), round.rejected());
        }
    }

    /**
     * Runs one round. A socket failure ends the round with what it has, logged by class only.
     *
     * @return the replies that passed, and the count of those that did not
     */
    public Round search() {
        Set<SsdpReplies.Found> found = new LinkedHashSet<>();
        Map<SsdpReplies.Rejection, Integer> rejected = new EnumMap<>(SsdpReplies.Rejection.class);
        int read = 0;
        long first = ticker.getAsLong();
        long windowNanos = Ticker.nanos(window);
        long intervalNanos = Ticker.nanos(interval);
        Deadline end = Deadline.at(ticker, first + windowNanos);
        try {
            channel.send(M_SEARCH);
            int sent = 1;
            long sendOffset = intervalNanos;
            while (!end.hasPassed() && read < MAX_DATAGRAMS) {
                boolean sendDue = sent < sends && sendOffset < windowNanos;
                Deadline nextSend = Deadline.at(ticker, first + sendOffset);
                Optional<SsdpChannel.Packet> packet = channel.receive(sendDue ? nextSend : end);
                if (packet.isPresent()) {
                    read++;
                    tally(readOrDrop(packet.get()), found, rejected);
                }
                if (sendDue && nextSend.hasPassed() && !end.hasPassed()) {
                    channel.send(M_SEARCH);
                    sent++;
                    sendOffset += intervalNanos;
                }
            }
        } catch (IOException e) {
            LOG.warn("An SSDP search failed: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        Round round = new Round(List.copyOf(found), read, rejected);
        logDrops(round);
        return round;
    }
}
