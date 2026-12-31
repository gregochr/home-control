package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * Without events, a command's read of the grouping that fails, as the one that confirms a join may, leaves the old
 * grouping stood by by nobody (ADR-0045).
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class CommandGroupingReadTest {

    private final NobodyLeftRig rig = new NobodyLeftRig();

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void aFailedConfirmingReadIsSaidAndTheNewGroupingIsKnownAboutASecondLater() {
        int anchor = rig.numbers.get(0);
        int joined = rig.numbers.get(1);
        assertThat(rig.named()).isEmpty();
        Object before = rig.values();
        // the join has worked: the speakers now name another coordinator, and the read that would confirm it fails
        Map<Integer, Integer> ports = IntStream.rangeClosed(1, 3).boxed()
            .collect(Collectors.toMap(n -> n, n -> rig.speaker(n).address().getPort()));
        // the first two of the document share a group: the end of one and the start of the next are taken out
        String grouped = SoapAnswers.zoneGroupState(ZoneXml.document(ports, anchor, joined, rig.numbers.get(2))
            .replaceFirst("</ZoneGroup><ZoneGroup [^>]*>", ""));
        rig.numbers.forEach(n -> rig.speaker(n).answer("GetZoneGroupState", grouped));
        rig.speaker(joined).once("GetZoneGroupState", new FakeSpeaker.Answer(500, ""));
        assertThat(read(joined)).isNotInstanceOf(CallResult.Ok.class);
        rig.pass(Duration.ZERO);

        assertThat(rig.named()).contains("playersFound", "lounge coordinator", "kitchen members");
        assertThat(rig.values()).isEqualTo(before);

        rig.pass(Duration.ofSeconds(2));

        assertThat(rig.named()).isEmpty();
        assertThat(rig.values()).isNotEqualTo(before);
    }

    /**
     * One ask follows, of the anchor. Its publication is reacted to while the source is still lost, since this rig
     * tells the listeners in the publisher's own thread, and that reaction reads once more, as after any retried read.
     */
    @Test
    void aFailedCommandReadIsAskedOfTheAnchorAndNotAgainAndAgain() {
        int anchor = rig.numbers.get(0);
        int other = rig.numbers.get(1);
        rig.speaker(other).once("GetZoneGroupState", new FakeSpeaker.Answer(500, ""));
        long asked = rig.groupingAsks(anchor);

        assertThat(read(other)).isNotInstanceOf(CallResult.Ok.class);
        rig.pass(Duration.ofSeconds(30));

        assertThat(rig.named()).isEmpty();
        assertThat(rig.groupingAsks(anchor)).isEqualTo(asked + 2);
    }

    @Test
    void aReadThatWasNeverMadeSaysNothing() {
        long asked = rig.groupingAsks(rig.numbers.get(0));

        assertThat(read(9)).isInstanceOf(CallResult.Unreachable.class);
        rig.pass(Duration.ofSeconds(2));

        assertThat(rig.named()).isEmpty();
        assertThat(rig.household).isEmpty();
        assertThat(rig.groupingAsks(rig.numbers.get(0))).isEqualTo(asked);
    }

    private CallResult<?> read(int from) {
        return rig.link.transport().readTopology(FakeIds.player(from),
            Deadline.after(rig.clock.ticker(), TestPatience.NETWORK));
    }
}
