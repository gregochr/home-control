package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.TimeUnit;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;

/**
 * The wait before a failed read of the household's is made again is what the failures since an answer make it.
 *
 * <p>The {@code @Timeout} is a hang guard on the whole test, not a wait for anything: time here is the manual clock's
 * and every real wait inside is {@link TestPatience}'s, so it is not patience and PIT does not shorten it.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class ReadWaitTest {

    private NobodyLeftRig rig;

    @AfterEach
    void stop() {
        if (rig != null) {
            rig.close();
        }
    }

    /** Every wait of a source's retry, and the retry itself, run by hand. */
    @Test
    void aRetryThatFindsNoAddressWaitsNoLongerForIt() {
        try (LinkRig link = new LinkRig(1)) {
            List<Duration> waits = new ArrayList<>();
            List<Runnable> due = new ArrayList<>();
            FullReads[] reads = new FullReads[1];
            ReadAgain again = new ReadAgain(key -> reads[0].read(key), (task, wait) -> {
                due.add(task);
                waits.add(wait);
            }, key -> true, Duration.ofSeconds(1), Duration.ofMinutes(1));
            reads[0] = new FullReads(link.transport, link.hub, link.applied, link.told, link.sources, link.ticker,
                TestPatience.SOCKET, again);
            // one that has left the topology has no address, and with no anchor there is nobody to ask in its place
            LinkKey gone = new LinkKey(FakeIds.player(9), EventService.ZONE_GROUP_TOPOLOGY);
            link.sources.lost(gone);
            reads[0].read(gone);
            for (int retry = 0; retry < 4; retry++) {
                due.get(retry).run();
            }
            link.speaker(1).fail("GetZoneGroupState", 500, "");

            reads[0].read(new LinkKey(link.player(1), EventService.ZONE_GROUP_TOPOLOGY));

            assertThat(waits).as("the retry still to come stands for this failure")
                .containsExactly(Duration.ofSeconds(1), Duration.ofSeconds(1), Duration.ofSeconds(1),
                    Duration.ofSeconds(1), Duration.ofSeconds(1));
        }
    }

    /**
     * With no address and no anchor, only a grouping that is lost while its subscription is live is left to a read:
     * one that is not lost, or whose subscription's first event will bring it, is not asked again.
     */
    @ParameterizedTest
    @CsvSource({"false,true", "true,false"})
    void nothingIsAskedAgainForAGroupingThatNeedsNoRead(boolean lost, boolean live) {
        try (LinkRig link = new LinkRig(1)) {
            List<Runnable> due = new ArrayList<>();
            ReadAgain again = new ReadAgain(key -> { }, (task, wait) -> due.add(task), key -> true,
                Duration.ofSeconds(1), Duration.ofMinutes(1));
            FullReads reads = new FullReads(link.transport, link.hub, link.applied, link.told, link.sources,
                link.ticker, TestPatience.SOCKET, again);
            link.sources.liveness(key -> live);
            LinkKey gone = new LinkKey(FakeIds.player(9), EventService.ZONE_GROUP_TOPOLOGY);
            if (lost) {
                link.sources.lost(gone);
            }

            reads.read(gone);

            assertThat(due).isEmpty();
        }
    }

    /** The two ways a grouping read is made other than as a retry: by a command, and by a search. */
    @ParameterizedTest
    @ValueSource(booleans = {true, false})
    void anAnsweredReadOfTheGroupingByAnyoneStartsItsWaitOver(boolean byACommand) {
        rig = new NobodyLeftRig(built -> built.numbers.forEach(built::answers), TestTimings.of(TestPatience.SOCKET,
            Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)));
        int anchor = rig.numbers.get(0);
        PlayerId player = FakeIds.player(anchor);
        refuseGrouping();
        assertThat(read(player, true)).isNotInstanceOf(CallResult.Ok.class);
        // asked again after 1, 1, 2, 4 and 8 seconds; the next is 16 seconds after the last of these
        rig.pass(Duration.ofSeconds(31));
        rig.numbers.forEach(rig::answers);

        assertThat(read(player, byACommand)).isInstanceOf(CallResult.Ok.class);
        refuseGrouping();
        long before = groupingAsks();
        rig.pass(Duration.ofSeconds(1));
        assertThat(groupingAsks()).as("the retry that was waiting, which fails").isEqualTo(before + 1);
        rig.pass(Duration.ofSeconds(1));

        assertThat(groupingAsks()).as("the first failure since the answer").isEqualTo(before + 2);
    }

    @Test
    void anAnsweredReadOfTheGroupingLeavesTheFavouritesWaitAsItIs() {
        rig = new NobodyLeftRig(built -> built.numbers.forEach(built::answers), TestTimings.of(TestPatience.SOCKET,
            Duration.ofSeconds(2), Duration.ofSeconds(1), Duration.ofMinutes(5)));
        int anchor = rig.numbers.get(0);
        rig.numbers.forEach(number -> rig.speaker(number).fail("Browse", 500, ""));
        rig.link.favouritesRead(false);
        // browsed after 1, 2, 4, 8 and 16 seconds; the next is 32 seconds after the last of these
        rig.pass(Duration.ofSeconds(31));

        assertThat(read(FakeIds.player(anchor), true)).isInstanceOf(CallResult.Ok.class);
        long before = rig.asks(anchor, "Browse");
        rig.pass(Duration.ofSeconds(32));
        assertThat(rig.asks(anchor, "Browse")).isEqualTo(before + 1);
        rig.pass(Duration.ofSeconds(5));

        assertThat(rig.asks(anchor, "Browse")).as("the wait after it has doubled again").isEqualTo(before + 1);
    }

    private void refuseGrouping() {
        rig.numbers.forEach(number -> rig.speaker(number).fail("GetZoneGroupState", 500, ""));
    }

    private long groupingAsks() {
        return rig.numbers.stream().mapToLong(rig::groupingAsks).sum();
    }

    /** As a command reads it, else as a search does, whose number for the read does not matter here. */
    private CallResult<?> read(PlayerId from, boolean byACommand) {
        Deadline deadline = Deadline.after(rig.clock.ticker(), TestPatience.NETWORK);
        CallResult<?> result = byACommand ? rig.link.transport().readTopology(from, deadline)
            : rig.link.transport().readTopology(from, deadline, 0);
        rig.pass(Duration.ZERO);
        return result;
    }
}
