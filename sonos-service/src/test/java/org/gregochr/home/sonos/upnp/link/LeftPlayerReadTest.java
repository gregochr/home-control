package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.stream.Collectors;
import java.util.stream.IntStream;
import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.testing.WatchingReports;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/** A read of a player begun before it left the household says nothing certain of it when it is back (ADR-0045). */
class LeftPlayerReadTest {

    private static final String[] ROOMS = {"lounge", "kitchen", "office"};

    private final NobodyLeftRig rig = new NobodyLeftRig();
    /** The player that leaves: not the anchor, which stays to say that it has. */
    private final int left = rig.numbers.get(2);
    private final int anchor = rig.numbers.get(0);

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aReadOfWhatItPlaysRestoresNothing() throws Exception {
        String late = Fixtures.text("soap/position-info.xml").replace("Track 1&lt;", "Track 9&lt;");

        RoomState back = backAfterLeavingDuring(EventService.AV_TRANSPORT, "GetPositionInfo", late);

        assertThat(back.track().title()).as("the late answer was taken").isEqualTo("Track 9");
        assertThat(back.unknown().names()).contains("playback", "track");
    }

    @Test
    void aReadOfItsSoundRestoresNothing() throws Exception {
        String late = Fixtures.text("soap/output-fixed.xml").replace("<CurrentFixed>0<", "<CurrentFixed>1<");

        RoomState back = backAfterLeavingDuring(EventService.RENDERING_CONTROL, "GetOutputFixed", late);

        assertThat(back.fixedVolume()).as("the late answer was taken").isTrue();
        assertThat(back.unknown().names()).contains("volume", "muted", "fixedVolume");
    }

    /**
     * A read of the player is held at its last call, the player leaves, the answer comes, and the player is named
     * again while it answers nothing that can be read.
     */
    private RoomState backAfterLeavingDuring(EventService service, String lastCall, String answer) throws Exception {
        CountDownLatch gate = new CountDownLatch(1);
        long asked = asks(lastCall);
        rig.speaker(left).once(lastCall, new FakeSpeaker.Held(gate, new FakeSpeaker.Answer(200, answer)));
        Thread reading = Thread.ofPlatform()
            .start(() -> rig.link.transport().refresh(FakeIds.player(left), service));
        WatchingReports.awaitTrue("the read is at its last call", () -> asks(lastCall) > asked);

        names(IntStream.rangeClosed(1, 3).filter(number -> number != left).toArray());
        gate.countDown();
        reading.join(TestPatience.NETWORK.toMillis());
        assertThat(reading.isAlive()).isFalse();
        rig.says(left, action -> rig.speaker(left).fail(action, 500, ""));
        int before = rig.sink.reports().size();
        names(1, 2, 3);

        // what is said of it as it comes back, before a check has had its say
        ResourceId room = SonosKinds.room(ResourceKey.of(ROOMS[left - 1]));
        return rig.sink.reports().stream().skip(before).filter(report -> report.resource().equals(room))
            .map(report -> (RoomState) report.state()).findFirst().orElseThrow();
    }

    /** The anchor names these players, and the link reads it. */
    private void names(int... numbers) {
        Map<Integer, Integer> ports = IntStream.rangeClosed(1, 3).boxed()
            .collect(Collectors.toMap(number -> number, number -> rig.speaker(number).address().getPort()));
        rig.speaker(anchor).answer("GetZoneGroupState", ZoneXml.answer(ports, numbers));
        rig.link.transport().refresh(FakeIds.player(anchor), EventService.ZONE_GROUP_TOPOLOGY);
    }

    private long asks(String action) {
        return rig.speaker(left).requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().contains("#" + action))
            .count();
    }
}
