package org.gregochr.home.sonos.config;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.AbstractExecutorService;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.TimeUnit;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.room.StateLock;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSsdpChannel;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.upnp.link.LinkClocks;
import org.gregochr.home.sonos.upnp.link.LinkSettings;
import org.gregochr.home.sonos.upnp.link.LossSpeaker;
import org.gregochr.home.sonos.upnp.link.SonosLink;
import org.gregochr.home.sonos.upnp.link.TestTimings;
import org.junit.jupiter.api.Test;

/** The favourites cache the beans build tells the link how each read went, so that a failed one is made again. */
class FavouritesRetryBeansTest {

    /** Runs each task where it is submitted, so that only the clock and the speaker decide what happens. */
    private static final class Inline extends AbstractExecutorService {

        @Override
        public void execute(Runnable task) {
            task.run();
        }

        @Override
        public void shutdown() {
            // Nothing to stop.
        }

        @Override
        public List<Runnable> shutdownNow() {
            return List.of();
        }

        @Override
        public boolean isShutdown() {
            return false;
        }

        @Override
        public boolean isTerminated() {
            return false;
        }

        @Override
        public boolean awaitTermination(long timeout, TimeUnit unit) {
            return true;
        }
    }

    private final LinkBeans beans = new LinkBeans();
    private final ManualClock clock = new ManualClock();
    private final ManualScheduler scheduler = new ManualScheduler(clock);
    private final FakeSsdpChannel channel = new FakeSsdpChannel(clock);
    private final ExecutorService executor = new Inline();

    private static long browses(FakeSpeaker speaker) {
        return speaker.requests().stream()
            .filter(request -> request.headers().getOrDefault("soapaction", "").contains("#Browse"))
            .count();
    }

    @Test
    void aFailedFavouritesReadIsAskedAgain() {
        try (FakeSpeaker speaker = FakeSpeaker.start()) {
            LossSpeaker.answers(speaker, "1", 20);
            LossSpeaker.grants(speaker, "uuid:FAKE-SID-1");
            LossSpeaker.found(speaker, channel);
            InetAddress loopback = InetAddress.getLoopbackAddress();
            int port = speaker.address().getPort();
            LinkSettings settings = new LinkSettings("", Optional.of(loopback), target -> Optional.empty(),
                new InetSocketAddress(loopback, 0), List.of(), TestTimings.of(Duration.ofSeconds(3),
                    Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)), TestPatience.SOCKET,
                Optional.empty());
            try (SonosLink link = beans.sonosLink(settings, new LinkClocks(clock, clock.ticker()), scheduler,
                executor, channel, beans.speakerAddresses(), address -> address.getPort() == port)) {
                SonosTransport transport = beans.sonosTransport(link);
                RoomStates states = new RoomStates(transport, new RecordingReports(),
                    TestSettings.pinned(Map.of(), Map.of()), StateLock.plain());
                FavouritesCache favourites = beans.favouritesCache(transport, executor, clock.ticker(), states, link);
                transport.addListener(states);
                transport.addListener(favourites);
                states.start();
                link.start();
                scheduler.advance(Duration.ofSeconds(1));
                speaker.always("Browse", new FakeSpeaker.Answer(500, ""));
                long before = browses(speaker);
                favourites.request();
                long failed = browses(speaker);
                assertThat(failed).as("the read that fails").isGreaterThan(before);

                scheduler.advance(Duration.ofSeconds(1));

                assertThat(browses(speaker)).as("asked again after the first wait").isGreaterThan(failed);
            }
        }
    }
}
