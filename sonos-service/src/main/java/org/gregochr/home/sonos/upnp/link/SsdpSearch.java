package org.gregochr.home.sonos.upnp.link;

import java.io.IOException;
import java.nio.charset.StandardCharsets;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

/**
 * One SSDP search round (PLAN 5.2): an M-SEARCH for {@code ZonePlayer:1} sent {@code sends} times, {@code interval}
 * apart, with replies collected until {@code window} after the first send. Time is read from the clock and waited
 * on through the {@link SsdpChannel}, so a test drives both by hand.
 */
public final class SsdpSearch {

    /**
     * What a round found.
     *
     * @param found the replies that passed {@link SsdpReplies}, one per player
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
    private static final int MAX_FOUND = 64;

    private final SsdpChannel channel;
    private final Clock clock;
    private final SpeakerEndpointPolicy policy;
    private final int sends;
    private final Duration interval;
    private final Duration window;

    /**
     * Creates a search.
     *
     * @param channel the multicast socket, or a fake
     * @param clock tells how much of the window is left
     * @param policy which addresses and ports a reply may name
     * @param sends how many M-SEARCHes to send (3)
     * @param interval the time between two sends (500 ms)
     * @param window how long after the first send replies are collected (3.5 s)
     */
    public SsdpSearch(SsdpChannel channel, Clock clock, SpeakerEndpointPolicy policy, int sends, Duration interval,
                      Duration window) {
        this.channel = channel;
        this.clock = clock;
        this.policy = policy;
        this.sends = sends;
        this.interval = interval;
        this.window = window;
    }

    /**
     * Runs one round. A socket failure ends the round with what it has, logged by class only.
     *
     * @return the replies that passed, and the count of those that did not
     */
    public Round search() {
        Map<PlayerId, SsdpReplies.Found> found = new LinkedHashMap<>();
        int dropped = 0;
        Instant first = clock.instant();
        Instant end = first.plus(window);
        try {
            channel.send(M_SEARCH);
            int sent = 1;
            Instant nextSend = first.plus(interval);
            while (clock.instant().isBefore(end)) {
                boolean sendDue = sent < sends && nextSend.isBefore(end);
                Optional<SsdpChannel.Packet> packet = channel.receive(sendDue ? nextSend : end);
                if (packet.isPresent()) {
                    Optional<SsdpReplies.Found> reply = SsdpReplies.parse(packet.get().text(),
                        packet.get().source(), policy);
                    reply.ifPresent(r -> remember(found, r));
                    dropped += reply.isPresent() ? 0 : 1;
                }
                if (sendDue && !clock.instant().isBefore(nextSend)) {
                    channel.send(M_SEARCH);
                    sent++;
                    nextSend = nextSend.plus(interval);
                }
            }
        } catch (IOException e) {
            LOG.warn("An SSDP search failed: {}", e.getClass().getSimpleName());
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        }
        return new Round(List.copyOf(found.values()), dropped);
    }

    private static void remember(Map<PlayerId, SsdpReplies.Found> found, SsdpReplies.Found reply) {
        if (found.size() < MAX_FOUND || found.containsKey(reply.id())) {
            found.put(reply.id(), reply);
        }
    }
}
