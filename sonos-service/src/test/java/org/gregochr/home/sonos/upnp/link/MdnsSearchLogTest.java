package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import ch.qos.logback.classic.Level;
import java.io.IOException;
import java.net.InetSocketAddress;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import org.gregochr.home.sonos.testing.FakeMdnsChannel;
import org.gregochr.home.sonos.testing.Ip;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.MdnsPacketBuilder;
import org.junit.jupiter.api.Test;

/** What a round logs: counts and the names of checks, never anything a packet said, and quiet when it worked. */
class MdnsSearchLogTest {

    /** Everything a packet or a socket of these tests could leak: ids, names, hosts, addresses. */
    private static final List<String> SECRETS = List.of("RINCON", "Sonos_", "FAKEHOUSEHOLD", "Living", "FAKEHOST",
        "192.0.2", "198.51.100", "device_description", "secret-detail");

    private final MdnsRig rig = new MdnsRig();

    private static void assertNothingLeaked(LogCapture log) {
        for (String line : log.everything()) {
            for (String secret : SECRETS) {
                assertThat(line).as("log line").doesNotContain(secret);
            }
        }
    }

    @Test
    void aRoundThatFoundNoSpeakerLogsOneInfoLineOfCounts() {
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), new byte[3]);
            rig.channel.packet(Duration.ofMillis(200), MdnsRig.source(10),
                MdnsPacketBuilder.with(MdnsRig.speaker(10), 2, 0x86));
            rig.channel.packet(Duration.ofMillis(300), new InetSocketAddress(Ip.v4(198, 51, 100, 7), 5353),
                MdnsRig.speaker(10));

            rig.search(3).search();

            assertThat(log.messages()).containsExactly("mDNS round found no speaker read=3 ignored=1 parsed=1 "
                + "dropped=2 reasons={TRUNCATED=1, OFF_LINK=1}");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.INFO);
            assertNothingLeaked(log);
        }
    }

    @Test
    void aRoundThatHeardNothingAtAllStillSaysSo() {
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            rig.search(3).search();

            assertThat(log.messages()).containsExactly(
                "mDNS round found no speaker read=0 ignored=0 parsed=0 dropped=0 reasons={}");
        }
    }

    @Test
    void aRoundThatFoundASpeakerLogsOnlyAtDebug() {
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            rig.speaks(10, 100).speaks(11, 200);
            rig.channel.packet(Duration.ofMillis(300), MdnsRig.source(12), MdnsRig.speaker(12));

            rig.search(3).search();

            assertThat(log.messages()).containsExactly("mDNS round found=3 read=3 ignored=0 parsed=3 dropped=0 "
                + "reasons={}");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.DEBUG);
            assertNothingLeaked(log);
        }
    }

    @Test
    void aSocketFailureIsLoggedByClassAloneAndThenTheCountsAreToo() {
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            rig.channel.failReceive(new IOException("secret-detail 192.0.2.10"));

            rig.search(3).search();

            assertThat(log.messages()).containsExactly("An mDNS search failed: IOException",
                "mDNS round found no speaker read=0 ignored=0 parsed=0 dropped=0 reasons={}");
            assertNothingLeaked(log);
        }
    }

    @Test
    void aPacketThatMakesTheCheckThrowIsLoggedByClassAlone() {
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            rig.channel.packet(Duration.ofMillis(100), MdnsRig.source(10), MdnsRig.speaker(10));
            MdnsSearch search = new MdnsSearch(() -> rig.channel, rig.clock.ticker(), address -> {
                throw new IllegalStateException("secret-detail " + address);
            }, 3, MdnsRig.INTERVAL, MdnsRig.WINDOW);

            search.search();

            assertThat(log.messages()).contains("An mDNS packet could not be read and was dropped: "
                + "IllegalStateException");
            assertNothingLeaked(log);
        }
    }

    @Test
    void aChannelThatCannotBeOpenedWarnsOnceWhenItBeginsAndSaysSoWhenItWorksAgain() {
        Deque<Object> outcomes = new ArrayDeque<>(List.of(new IOException("secret-detail 192.0.2.10"),
            new IOException("secret-detail again"), rig.channel, new IllegalStateException("secret-detail")));
        MdnsSearch search = new MdnsSearch(() -> {
            Object next = outcomes.removeFirst();
            if (next instanceof FakeMdnsChannel channel) {
                return channel;
            }
            if (next instanceof IOException failure) {
                throw failure;
            }
            throw (RuntimeException) next;
        }, rig.clock.ticker(), MdnsRig.ANY_1400, 3, MdnsRig.INTERVAL, MdnsRig.WINDOW);
        try (LogCapture log = new LogCapture(MdnsSearch.class)) {
            MdnsSearch.Round first = search.search();
            MdnsSearch.Round second = search.search();
            MdnsSearch.Round third = search.search();
            MdnsSearch.Round fourth = search.search();

            assertThat(first.found()).isEmpty();
            assertThat(second.read()).isZero();
            assertThat(third.read()).isZero();
            assertThat(fourth.found()).isEmpty();
            assertThat(log.messages()).containsExactly("mDNS search unavailable: IOException",
                "mDNS search available again",
                "mDNS round found no speaker read=0 ignored=0 parsed=0 dropped=0 reasons={}",
                "mDNS search unavailable: IllegalStateException");
            assertThat(log.events()).extracting(event -> event.getLevel()).containsExactly(Level.WARN, Level.INFO,
                Level.INFO, Level.WARN);
            assertNothingLeaked(log);
        }
    }

    @Test
    void aRoundAfterAnOpenThatFailedStillFindsTheSpeakers() {
        Deque<Boolean> fails = new ArrayDeque<>(List.of(true, false));
        rig.speaks(10, 100);
        MdnsSearch search = new MdnsSearch(() -> {
            if (fails.removeFirst()) {
                throw new IOException("no interface");
            }
            return rig.channel;
        }, rig.clock.ticker(), MdnsRig.ANY_1400, 3, MdnsRig.INTERVAL, MdnsRig.WINDOW);

        assertThat(search.search().found()).isEmpty();
        assertThat(search.search().found()).containsExactly(MdnsRig.claim(10));
    }

    @Test
    void aRoundWhoseThreadIsInterruptedEndsEmptyAndTheNextRoundOpensAndWorks() {
        FakeMdnsChannel interrupted = new FakeMdnsChannel(rig.clock).interruptOnReceive();
        FakeMdnsChannel working = new FakeMdnsChannel(rig.clock);
        working.packet(Duration.ofMillis(100), MdnsRig.source(10), MdnsRig.speaker(10));
        Deque<FakeMdnsChannel> channels = new ArrayDeque<>(List.of(interrupted, working));
        MdnsSearch search = new MdnsSearch(channels::removeFirst, rig.clock.ticker(), MdnsRig.ANY_1400, 3,
            MdnsRig.INTERVAL, MdnsRig.WINDOW);

        MdnsSearch.Round first = search.search();
        boolean wasInterrupted = Thread.interrupted();
        MdnsSearch.Round second = search.search();

        assertThat(first.found()).isEmpty();
        assertThat(wasInterrupted).isTrue();
        assertThat(interrupted.closed()).isTrue();
        assertThat(second.found()).containsExactly(MdnsRig.claim(10));
        assertThat(working.closed()).isTrue();
        assertThat(Thread.currentThread().isInterrupted()).isFalse();
    }
}
