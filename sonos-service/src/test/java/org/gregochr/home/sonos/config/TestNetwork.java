package org.gregochr.home.sonos.config;

import java.net.Inet4Address;
import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.testing.Pause;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.upnp.SpeakerEndpointPolicy;
import org.gregochr.home.sonos.upnp.link.AdvertisedSubnet;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.upnp.link.MdnsChannel;
import org.gregochr.home.sonos.upnp.link.SsdpChannel;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;

/**
 * What the test profile leaves out: the SSDP socket, the address policy and the link's settings. This default finds
 * nothing and looks nowhere, so a context starts with no speaker at all; {@link #settings} builds the settings
 * that a test with fake speakers uses.
 */
@TestConfiguration(proxyBeanMethods = false)
public class TestNetwork {

    /** Every status the watchdog asked the halter to halt with. */
    public static final List<Integer> HALTS = new CopyOnWriteArrayList<>();

    /** An SSDP socket that hears nothing, and waits out the time it is given the way a real one does. */
    public static final class SilentChannel implements SsdpChannel {

        private final List<Instant> sends = new CopyOnWriteArrayList<>();

        /** The moments searches were sent. */
        public List<Instant> sends() {
            return new ArrayList<>(sends);
        }

        @Override
        public void send(byte[] datagram) {
            sends.add(Instant.now());
        }

        @Override
        public Optional<Packet> receive(Deadline until) throws InterruptedException {
            Pause.until(until);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            return Optional.empty();
        }

        @Override
        public void close() {
            // Nothing is open.
        }
    }

    /** An mDNS channel that hears nothing, and waits out the time it is given the way a real one does. */
    public static final class SilentMdnsChannel implements MdnsChannel {

        @Override
        public void sendQuery() {
            // Nothing is sent.
        }

        @Override
        public Optional<Packet> receive(Deadline until) throws InterruptedException {
            Pause.until(until);
            if (Thread.interrupted()) {
                throw new InterruptedException();
            }
            return Optional.empty();
        }

        @Override
        public AdvertisedSubnet.Prefix network() {
            return new AdvertisedSubnet.Prefix((Inet4Address) Ip.v4(127, 0, 0, 1), 8);
        }

        @Override
        public void close() {
            // Nothing is open.
        }
    }

    /**
     * Link settings for a test: the production timings, except that a search is one quick send, with the given
     * seeds, listening on any free loopback port.
     *
     * @param seeds speakers to ask when the search finds nothing
     * @return the settings
     */
    public static LinkSettings settings(List<InetSocketAddress> seeds) {
        return settings(seeds, Duration.ofMillis(100), Duration.ofSeconds(1), Duration.ofMillis(50));
    }

    /**
     * Link settings for a context whose link finds nothing and need not: its first search closes at once (a window
     * of zero sends the one query and collects nothing) and the next is an hour away, so a context that stays in the
     * JVM after its test class has ended (Spring keeps one cached) never goes on searching and logging into
     * whichever test is capturing logs at that moment.
     *
     * @return the settings
     */
    static LinkSettings quiet() {
        return settings(List.of(), Duration.ofHours(1), Duration.ofHours(1), Duration.ZERO);
    }

    private static LinkSettings settings(List<InetSocketAddress> seeds, Duration rediscoveryMin,
                                         Duration rediscoveryMax, Duration window) {
        InetAddress loopback = InetAddress.getLoopbackAddress();
        LinkTimings timings = new LinkTimings(1, Duration.ofMillis(10), window, Duration.ofSeconds(5),
            rediscoveryMin, rediscoveryMax, TestPatience.SOCKET, Duration.ofSeconds(5),
            Duration.ofSeconds(60), Duration.ofMinutes(5), Duration.ofSeconds(10), Duration.ofSeconds(10),
            Duration.ofSeconds(1), Duration.ofMinutes(5), 0.8, Duration.ofSeconds(2), 16, 32, 256 * 1024,
            Duration.ofMinutes(3), 1, Duration.ofMillis(10), window);
        return new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
            new InetSocketAddress(loopback, 0), seeds, timings, TestPatience.SOCKET,
            Optional.of(local -> new SilentMdnsChannel()));
    }

    @Bean
    SsdpChannel silentChannel() {
        return new SilentChannel();
    }

    @Bean
    SpeakerEndpointPolicy refuseEverySpeaker() {
        return address -> false;
    }

    @Bean
    LinkSettings noSeeds() {
        return quiet();
    }

    @Bean
    Halter recordingHalter() {
        return HALTS::add;
    }
}
