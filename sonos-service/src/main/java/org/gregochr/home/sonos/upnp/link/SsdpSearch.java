package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.LinkedHashSet;
import java.util.List;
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
     * @param dropped how many datagrams failed a check and were counted, never logged
     */
    public record Round(List<SsdpReplies.Found> found, int dropped) {

        /**
         * Copies the replies.
         *
         * @throws NullPointerException if the list is null
         */
        public Round {
            found = List.copyOf(found);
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
    private Optional<SsdpReplies.Found> parseOrDrop(SsdpChannel.Packet packet) {
        try {
            return SsdpReplies.parse(packet.text(), packet.source(), policy);
        } catch (RuntimeException e) {
            LOG.warn("An SSDP reply could not be read and was dropped: {}", e.getClass().getSimpleName());
            return Optional.empty();
        }
    }

    /**
     * Runs one round. A socket failure ends the round with what it has, logged by class only.
     *
     * @return the replies that passed, and the count of those that did not
     */
    public Round search() {
        Set<SsdpReplies.Found> found = new LinkedHashSet<>();
        int dropped = 0;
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
                    Optional<SsdpReplies.Found> reply = parseOrDrop(packet.get());
                    reply.filter(r -> found.size() < MAX_CLAIMS).ifPresent(found::add);
                    dropped += reply.isPresent() ? 0 : 1;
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
        return new Round(List.copyOf(found), dropped);
    }
}
