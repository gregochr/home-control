package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Clock;
import java.util.Map;

import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class GenaClientTest {

    private static final String PATH = "/MediaRenderer/AVTransport/Event";
    private static final String CALLBACK = "http://192.0.2.1:3400/notify/abc";
    private static final String SID = "uuid:FAKE-SID-1";
    private static final java.time.Duration LONG = TestPatience.NETWORK;

    private FakeSpeaker speaker;
    private GenaClient gena;

    @BeforeEach
    void start() {
        speaker = FakeSpeaker.start();
        gena = new GenaClient(Clock.systemUTC(), TestPatience.NETWORK, 1_000_000);
    }

    @AfterEach
    void stop() {
        gena.close();
        speaker.close();
    }

    private static Answer granted(String sid, String timeout) {
        Map<String, String> headers = new java.util.HashMap<>();
        if (sid != null) {
            headers.put("SID", sid);
        }
        if (timeout != null) {
            headers.put("TIMEOUT", timeout);
        }
        return new Answer(200, "", headers);
    }

    private GenaResult subscribe() {
        return gena.subscribe(speaker.address(), EventService.AV_TRANSPORT, CALLBACK, LONG);
    }

    @Test
    void aSubscribeCarriesTheCallbackTheEventNtAndTheRequestedLease() throws InterruptedException {
        speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, "Second-1800"));
        assertThat(subscribe()).isEqualTo(new GenaResult.Granted(SID, 1800));
        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.method()).isEqualTo("SUBSCRIBE");
        assertThat(request.path()).isEqualTo(PATH);
        assertThat(request.headers()).containsEntry("callback", "<" + CALLBACK + ">")
            .containsEntry("nt", "upnp:event").containsEntry("timeout", "Second-1800").doesNotContainKey("sid");
    }

    @Test
    void everyServiceHasItsOwnEventPath() {
        assertThat(GenaClient.path(EventService.AV_TRANSPORT)).isEqualTo(PATH);
        assertThat(GenaClient.path(EventService.RENDERING_CONTROL)).isEqualTo("/MediaRenderer/RenderingControl/Event");
        assertThat(GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY)).isEqualTo("/ZoneGroupTopology/Event");
        assertThat(GenaClient.path(EventService.CONTENT_DIRECTORY)).isEqualTo("/MediaServer/ContentDirectory/Event");
    }

    @Test
    void theLeaseTheSpeakerGrantsIsUsedWithinItsBounds() {
        speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, "Second-60"));
        assertThat(subscribe()).isEqualTo(new GenaResult.Granted(SID, 60));
        speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, "Second-86400"));
        assertThat(subscribe()).isEqualTo(new GenaResult.Granted(SID, 86_400));
        speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, "Second-3600"));
        assertThat(subscribe()).isEqualTo(new GenaResult.Granted(SID, 3600));
    }

    @Test
    void aMissingOrOutOfRangeLeaseIsReplacedByTheRequestedOneAndWarned() {
        for (String timeout : new String[] {null, "Second-59", "Second-86401", "infinite", "Second-", "Second-x1"}) {
            speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, timeout));
            try (LogCapture log = new LogCapture()) {
                assertThat(subscribe()).as(String.valueOf(timeout)).isEqualTo(new GenaResult.Granted(SID, 1800));
                assertThat(log.messages()).anyMatch(message -> message.contains("1800 seconds is assumed"));
                assertThat(log.everything()).noneMatch(line -> line.contains(SID));
            }
        }
    }

    @Test
    void aGrantWithNoOrAnUnusableSidFails() {
        speaker.always(FakeSpeaker.subscribe(PATH), granted(null, "Second-1800"));
        assertThat(subscribe()).isInstanceOf(GenaResult.Failed.class);
        speaker.always(FakeSpeaker.subscribe(PATH), granted("bad sid with spaces", "Second-1800"));
        assertThat(subscribe()).isInstanceOf(GenaResult.Failed.class);
    }

    @Test
    void aGrantedResultNeverPrintsItsSid() {
        assertThat(new GenaResult.Granted(SID, 1800).toString()).doesNotContain(SID).contains("1800");
    }

    @Test
    void statusesMapToResults() {
        assertThat(subscribeAnswering(401)).isInstanceOf(GenaResult.Disabled.class);
        assertThat(subscribeAnswering(403)).isInstanceOf(GenaResult.Disabled.class);
        assertThat(subscribeAnswering(412)).isInstanceOf(GenaResult.PreconditionFailed.class);
        assertThat(subscribeAnswering(500)).isInstanceOf(GenaResult.Failed.class);
        assertThat(subscribeAnswering(204)).isInstanceOf(GenaResult.Failed.class);
    }

    private GenaResult subscribeAnswering(int status) {
        speaker.always(FakeSpeaker.subscribe(PATH), new Answer(status, "x", Map.of("SID", SID)));
        return subscribe();
    }

    @Test
    void aRenewalSendsTheSidAndNoCallback() throws InterruptedException {
        speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, "Second-1800"));
        GenaResult result = gena.renew(speaker.address(), EventService.AV_TRANSPORT, SID, LONG);
        assertThat(result).isEqualTo(new GenaResult.Granted(SID, 1800));
        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.headers()).containsEntry("sid", SID).containsEntry("timeout", "Second-1800")
            .doesNotContainKey("callback").doesNotContainKey("nt");
    }

    @Test
    void aRenewalThatIsRefusedBecauseTheSidIsUnknownIsPreconditionFailed() {
        speaker.always(FakeSpeaker.subscribe(PATH), new Answer(412, "", Map.of()));
        assertThat(gena.renew(speaker.address(), EventService.AV_TRANSPORT, SID, LONG))
            .isInstanceOf(GenaResult.PreconditionFailed.class);
    }

    @Test
    void anUnsubscribeSendsTheSidAndIsReleasedOn200() throws InterruptedException {
        speaker.always(FakeSpeaker.unsubscribe(PATH), new Answer(200, "", Map.of()));
        assertThat(gena.unsubscribe(speaker.address(), EventService.AV_TRANSPORT, SID, LONG))
            .isInstanceOf(GenaResult.Released.class);
        FakeSpeaker.Recorded request = speaker.awaitRequest();
        assertThat(request.method()).isEqualTo("UNSUBSCRIBE");
        assertThat(request.headers()).containsEntry("sid", SID);
    }

    @Test
    void anUnsubscribeThatIsNotAnsweredWith200IsClassified() {
        speaker.always(FakeSpeaker.unsubscribe(PATH), new Answer(412, "", Map.of()));
        assertThat(gena.unsubscribe(speaker.address(), EventService.AV_TRANSPORT, SID, LONG))
            .isInstanceOf(GenaResult.PreconditionFailed.class);
        speaker.always(FakeSpeaker.unsubscribe(PATH), new Answer(500, "", Map.of()));
        assertThat(gena.unsubscribe(speaker.address(), EventService.AV_TRANSPORT, SID, LONG))
            .isInstanceOf(GenaResult.Failed.class);
    }

    @Test
    void theLeaseUnitIsCaseInsensitive() {
        for (String timeout : new String[] {"second-300", "SECOND-300"}) {
            speaker.always(FakeSpeaker.subscribe(PATH), granted(SID, timeout));
            assertThat(subscribe()).as(timeout).isEqualTo(new GenaResult.Granted(SID, 300));
        }
    }
}
