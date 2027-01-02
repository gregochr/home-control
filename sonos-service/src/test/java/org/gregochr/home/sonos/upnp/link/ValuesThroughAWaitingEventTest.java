package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;

/**
 * Through the whole link: an event of a station waits to be applied while the speaker refuses, and the queue it then
 * plays was filled unheard (ADR-0045).
 */
class ValuesThroughAWaitingEventTest {

    private static final String SID = "uuid:FAKE-SID-1";
    private static final String[] ACTIONS = {"GetHouseholdID", "GetZoneGroupState", "GetTransportInfo",
        "GetPositionInfo", "GetMediaInfo", "GetVolume", "GetMute", "GetOutputFixed", "Browse"};

    private final LossRig rig = new LossRig();

    @AfterEach
    void stop() {
        rig.close();
    }

    private void sends(long seq) {
        String body = LossSpeaker.playingFrom("x-sonosapi-stream:s0001?sid=254");
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), EventService.AV_TRANSPORT, SID, seq,
            body.length(), body)).isEqualTo(200);
    }

    private void says(EventService service, String fixture) {
        String body = Fixtures.text(fixture).strip();
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), service, SID, 0, body.length(), body))
            .isEqualTo(200);
    }

    @Test
    void whereTheQueueCameFromIsNotStoodByOnTheWordOfAnEventThatWaitedThroughALoss() {
        // the first event of the subscription, which the link has not applied when the speaker starts to refuse
        rig.gate.holdAfter(0);
        sends(0);
        rig.gate.awaitHeld(1);

        for (String action : ACTIONS) {
            rig.speaker.fail(action, 403, "");
        }
        rig.advance(Duration.ofMinutes(5));
        assertThat(rig.room().unknown().names()).as("the loss is real").contains("playback");
        // the player answers again before the event is applied: only the loss since it arrived is against it
        LossSpeaker.answers(rig.speaker, "2", 20);
        rig.speaker.answer("GetMediaInfo", SoapAnswers.response("GetMediaInfo", "AVTransport", "<CurrentURI>"
            + "x-rincon-queue:" + FakeIds.PLAYER_1 + "#0</CurrentURI><CurrentURIMetaData></CurrentURIMetaData>"));
        rig.advance(Duration.ofMinutes(5));
        assertThat(rig.room().unknown().names()).as("the player is usable again").doesNotContain("playback");
        rig.gate.runNext();
        rig.advance(Duration.ofMinutes(5));

        assertThat(rig.room().unknown().names()).contains("item", "streamTitle").doesNotContain("playback");

        // the other subscriptions are heard, so that nothing but the queue's source is unheard
        int port = rig.link.eventPort();
        assertThat(LossSpeaker.sendsVolume(rig.speaker, port, 0, 20)).isEqualTo(200);
        says(EventService.ZONE_GROUP_TOPOLOGY, "propertyset/propertyset-zonegroup.xml");
        says(EventService.CONTENT_DIRECTORY, "propertyset/propertyset-contentdirectory.xml");
        Eventually.await("the rest is heard", () -> !rig.room().unknown().names().contains("coordinator")
            && !rig.room().unknown().names().contains("volume"));
        assertThat(rig.room().unknown().names()).contains("favourite", "item");

        sends(1);
        Eventually.await("an event says the queue's source again",
            () -> !rig.room().unknown().names().contains("favourite")
                && !rig.room().unknown().names().contains("item"));
    }
}
