package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/**
 * The rule for values (ADR-0045) through real losses, driven from outside: by what a speaker answers and by the
 * clock, which the service had before it had a name for a loss. The literals are what that service showed, run on
 * it with this same sequence; here the same sequence must show them still. A change of grouping or of the favourites
 * that goes unheard is lost with its renewals, as the other sources are. Events dropped by the
 * service's own full queue are {@link ValuesThroughAnOverflowTest}.
 */
class ValuesThroughALossTest {

    private static final String SPEAKING = "true false lounge [lounge] PLAYING 20 true false Track 1 other null "
        + "apple-music album null art0";
    private static final String REREAD = "true false lounge [lounge] PLAYING 20 true false Track 2 other null "
        + "apple-music album null art1";
    private static final String CHANGED = "true false lounge [lounge] PLAYING 30 true false Track 3 other null "
        + "apple-music album null art2";
    private static final String SILENT = "false false lounge [lounge] PLAYING 30 true false Track 3 other null "
        + "apple-music album null art2";
    private static final String HOME_HEARD = "d7722d9b90c14d2f true 1 ssdp false false "
        + "[favourites/invented_pin] off";
    private static final String HOME_DEAF = "d7722d9b90c14d2f true 1 ssdp false true [favourites/invented_pin] off";
    private static final String HOME_GONE = "d7722d9b90c14d2f false 1 none false true "
        + "[favourites/invented_pin] off";

    private static final String BACK = "true false lounge [lounge] PLAYING 40 true false Track 4 other null "
        + "apple-music album null art3";
    private static final String HEARD_AGAIN = "true false lounge [lounge] PLAYING 45 true false Track 5 other null "
        + "apple-music album null art4";
    private static final String HOME_FOUND = "d7722d9b90c14d2f true 1 none false true "
        + "[favourites/invented_pin] off";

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
    void everyValueIsWhatItWasThroughRenewalsLostAndASpeakerGone() {
        assertShown(SPEAKING, HOME_HEARD);

        // an event too large to take, after which what plays is read again
        LossSpeaker.answers(rig.speaker, "2", 20);
        assertThat(LossSpeaker.sendsTooMuch(rig.speaker, rig.link.eventPort())).isEqualTo(413);
        assertShown(REREAD, HOME_HEARD);

        // renewals get no answer: the connection is closed, as a stalled one would cost its real call limit each time
        LossSpeaker.subscriptions(rig.speaker, new FakeSpeaker.Reset());
        rig.scheduler.advance(Duration.ofSeconds(1500));
        assertShown(REREAD, HOME_DEAF);

        // refused, and the speaker changes unheard
        LossSpeaker.subscriptions(rig.speaker, new FakeSpeaker.Answer(500, ""));
        LossSpeaker.answers(rig.speaker, "3", 30);
        assertShown(REREAD, HOME_DEAF);

        // given up and the leases ended: a sweep reads what changed
        rig.scheduler.advance(Duration.ofMinutes(30));
        assertShown(CHANGED, HOME_DEAF);
        assertThat(rig.room().unknown().names()).as("the loss is real").contains("playback");

        LossSpeaker.grants(rig.speaker, "uuid:FAKE-SID-2");
        rig.scheduler.advance(Duration.ofMinutes(30));
        assertShown(CHANGED, HOME_DEAF);

        LossSpeaker.stopsAnswering(rig.speaker);
        rig.scheduler.advance(Duration.ofMinutes(30));
        assertShown(SILENT, HOME_GONE);

        // answering again, and found: nothing changes until the next search and sweep
        LossSpeaker.answers(rig.speaker, "4", 40);
        LossSpeaker.grants(rig.speaker, "uuid:FAKE-SID-3");
        LossSpeaker.found(rig.speaker, rig.channel);
        rig.scheduler.advance(Duration.ofSeconds(15));
        assertShown(SILENT, HOME_GONE);

        rig.scheduler.advance(Duration.ofSeconds(45));
        assertShown(BACK, HOME_FOUND);

        // its new subscriptions send no first event, so what is read of it is shown and not stood by
        rig.scheduler.advance(Duration.ofSeconds(300));
        assertShown(BACK, HOME_DEAF);
        assertThat(rig.room().unknown().names()).contains("playback", "volume", "coordinator");

        // the first events arrive, saying what has changed since it was read: it is stood by again
        // the relay says it is off, as the running service has it say at its start
        rig.states.relayStatus("off");
        LossSpeaker.answers(rig.speaker, "5", 45);
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), "uuid:FAKE-SID-3", "5", 45);
        Eventually.await("what the first events say", () -> rig.roomShown().equals(HEARD_AGAIN)
            && rig.homeShown().equals(HOME_HEARD));
        Eventually.await("nothing unknown", () -> rig.room().unknown().names().isEmpty()
            && rig.home().unknown().names().isEmpty());
        assertShown(HEARD_AGAIN, HOME_HEARD);
    }

    private void assertShown(String room, String home) {
        assertThat(rig.roomShown()).isEqualTo(room);
        assertThat(rig.homeShown()).isEqualTo(home);
    }
}
