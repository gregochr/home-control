package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * With eventing off, what the household says of itself is heard only while there is a speaker to read it from
 * (ADR-0045).
 */
class NobodyLeftToReadTest {

    private static final List<String> ALL = List.of("playersFound", "unresolved", "lounge coordinator",
        "lounge members", "kitchen coordinator", "kitchen members", "office coordinator", "office members");

    private final NobodyLeftRig rig = new NobodyLeftRig();

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void theAnchorGoingWhileAnotherAnswersLosesNothingOfTheHousehold() {
        rig.goes(rig.numbers.get(0));

        assertThat(rig.named()).isEmpty();
        assertThat(rig.household).isEmpty();
    }

    @Test
    void theLastSpeakerGoingLosesTheHouseholdOnceAndKeepsItsValues() {
        List<Object> before = rig.values();
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));
        assertThat(rig.named()).isEmpty();

        rig.goes(rig.numbers.get(2));

        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        assertThat(rig.values()).isEqualTo(before);
        assertThat(rig.household).singleElement().satisfies(loss -> {
            assertThat(loss.topology()).isTrue();
            assertThat(loss.favourites()).isTrue();
            assertThat(loss.players()).as("told with what the last speaker alone could say").hasSize(2);
        });
    }

    @Test
    void aSpeakerThatComesBackAndIsReadGivesTheHouseholdBack() {
        rig.numbers.forEach(rig::goes);

        rig.comesBack(rig.numbers.get(2));

        assertThat(rig.named()).isEmpty();
    }

    @Test
    void theLastSpeakerRefusingLosesTheHouseholdAsOneGoingDoes() {
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));

        rig.refuses(rig.numbers.get(2));

        assertThat(rig.named()).containsExactlyElementsOf(ALL);
    }

    @Test
    void aReadOfTheGroupingBegunBeforeTheLossRestoresNothing() throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        int last = rig.numbers.get(2);
        rig.goes(rig.numbers.get(0));
        rig.goes(rig.numbers.get(1));
        long asked = rig.groupingAsks(last);
        rig.speaker(last).once("GetZoneGroupState", new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200,
            ZoneXml.answer(Map.of(1, rig.speaker(1).address().getPort(), 2, rig.speaker(2).address().getPort(), 3,
                rig.speaker(3).address().getPort()), 1, 2, 3))));
        Thread reading = Thread.ofPlatform().start(() -> rig.link.transport()
            .refresh(FakeIds.player(last), EventService.ZONE_GROUP_TOPOLOGY));
        WatchingReports.awaitTrue("the read is at the speaker", () -> rig.groupingAsks(last) > asked);

        rig.goes(last);
        assertThat(rig.named()).containsExactlyElementsOf(ALL);
        gate.countDown();
        reading.join(TestPatience.SOCKET.toMillis());

        assertThat(reading.isAlive()).isFalse();
        assertThat(rig.named()).containsExactlyElementsOf(ALL);
    }
}
