package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.room.HomeState;
import org.gregochr.home.sonos.room.SonosKinds;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The rule for values (ADR-0045) through the service's own full queue: the listeners' queue is stopped and filled,
 * and one event's report is dropped. The literals are what the service showed before it had a name for a loss, run on
 * it with this same sequence.
 */
class ValuesThroughAnOverflowTest {

    private static final String ROOM = "true false lounge [lounge] PLAYING %d true false Track 1 other null "
        + "apple-music album null art0";
    private static final String HOME_HEARD = "d7722d9b90c14d2f true 1 ssdp false false "
        + "[favourites/invented_pin] off";
    /** The dropped report was the subscription's first, so it counts as silent. */
    private static final String HOME_DEAF = "d7722d9b90c14d2f true 1 ssdp false true [favourites/invented_pin] off";

    /** Never heard of by its subscription, unlike the sound, whose next event arrives. */
    private static final String[] WHAT_PLAYS = {"art", "coordinator", "favourite", "item", "members", "playback",
        "source", "streamTitle", "track"};

    private LossRig rig;

    @BeforeEach
    void start() {
        rig = new LossRig();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    @Test
    void anEventDroppedByTheFullQueue() throws InterruptedException {
        assertShown(20, HOME_HEARD);
        // the consumer of the listeners' queue stops before its first call, and the queue fills behind it
        rig.gate.holdAfter(0);
        for (int call = 0; call < ListenerHub.QUEUE_CAPACITY; call++) {
            rig.link.householdChanged();
        }
        rig.gate.assertHeld(1);
        // one report more than fits: the resynchronisation asked for is stopped too, after the event's own lane
        LossSpeaker.answers(rig.speaker, "1", 25);
        rig.gate.holdAfter(1);
        assertThat(LossSpeaker.sendsVolume(rig.speaker, rig.link.eventPort(), 0, 25)).isEqualTo(200);
        rig.gate.awaitHeld(1);

        rig.gate.runNext();
        assertShown(20, HOME_HEARD);
        assertUnknown("art", "coordinator", "favourite", "fixedVolume", "item", "members", "muted", "playback",
            "source", "streamTitle", "track", "volume");
        rig.gate.runNext();
        rig.scheduler.advance(Duration.ofMinutes(1));
        assertShown(25, HOME_DEAF);
        assertUnknown(WHAT_PLAYS);
        LossSpeaker.answers(rig.speaker, "1", 35);
        LossSpeaker.sendsVolume(rig.speaker, rig.link.eventPort(), 1, 35);
        Eventually.await("the next report", () -> rig.room().volume() == 35);
        assertShown(35, HOME_DEAF);
        assertUnknown(WHAT_PLAYS);
    }

    /** What is named unknown of the room, and always these of the household, whose grouping nothing was heard of. */
    private void assertUnknown(String... room) {
        assertThat(rig.room().unknown().names()).containsExactly(room);
        assertThat(((HomeState) rig.sink.latest().get(SonosKinds.HOME)).unknown().names())
            .containsExactly("playersFound", "relay", "unresolved");
    }

    private void assertShown(int volume, String home) {
        assertThat(rig.roomShown()).isEqualTo(ROOM.formatted(volume));
        assertThat(rig.homeShown()).isEqualTo(home);
    }
}
