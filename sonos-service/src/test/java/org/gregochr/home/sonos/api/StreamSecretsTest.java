package org.gregochr.home.sonos.api;

import static org.assertj.core.api.Assertions.assertThat;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.asyncDispatch;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.get;
import static org.springframework.test.web.servlet.request.MockMvcRequestBuilders.post;

import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.atomic.AtomicInteger;

import org.gregochr.home.platform.core.state.Subscriber;
import org.gregochr.home.platform.core.testing.RecordingSubscriber;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;
import org.springframework.mock.web.MockHttpServletResponse;
import org.springframework.test.web.servlet.MvcResult;
import org.springframework.test.web.servlet.request.MockHttpServletRequestBuilder;

/**
 * A stream's URL can carry a token. It goes to the speaker and nowhere else: not into a log line, an outcome, a
 * problem, an event, the state or the list of recent commands, whether the play succeeds or fails and whatever the
 * speaker reports back as the track.
 */
class StreamSecretsTest extends SonosApiTestBase {

    private static final String TOKEN = "t0k3n-s3cr3t";
    private static final String HOST = "stream.example.com";
    private static final String BODY = "{\"url\":\"http://" + HOST + "/live?token=" + TOKEN
        + "\",\"title\":\"Radio\"}";

    private MockHttpServletResponse performAndWait(MockHttpServletRequestBuilder builder) throws Exception {
        MvcResult result = mvc.perform(builder.header("Prefer", "wait=10")).andReturn();
        if (result.getRequest().isAsyncStarted()) {
            result = mvc.perform(asyncDispatch(result)).andReturn();
        }
        return result.getResponse();
    }

    /**
     * The context is shared by the tests of this class and by every repeat in a JVM, so a report that repeats an
     * earlier one changes nothing and publishes nothing, and a check that nothing shows would prove nothing. Each
     * report therefore carries a number no earlier one had.
     */
    private static final AtomicInteger REPORTS = new AtomicInteger();

    private static PlayerReport playingWithTitle(String uri, String title) {
        String unique = title + " #" + REPORTS.incrementAndGet();
        return new PlayerReport(null, uri, SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track(unique, "Artist", null)), null, null, null);
    }

    private void assertNothingShows(List<String> seen) {
        for (String text : seen) {
            assertThat(text).doesNotContain(TOKEN).doesNotContain(HOST);
        }
    }

    private List<String> everythingVisible(RecordingSubscriber events, LogCapture log, String response)
        throws Exception {
        List<String> seen = new ArrayList<>(log.everythingFrom("org.gregochr"));
        seen.add(response);
        seen.add(mvc.perform(get("/v1/commands")).andReturn().getResponse().getContentAsString());
        seen.add(mvc.perform(get("/v1/state")).andReturn().getResponse().getContentAsString());
        seen.add(events.events().toString());
        return seen;
    }

    @Test
    void aStreamThatPlaysShowsItsUrlNowhereEvenWhenTheSpeakerReportsItAsTheTitle() throws Exception {
        RecordingSubscriber events = new RecordingSubscriber();
        Subscriber subscriber = store.subscribe(null, events);
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/stream"), BODY));
            String played = "x-rincon-mp3radio://" + HOST + "/live?token=" + TOKEN;
            sonos.report(1, playingWithTitle(played, played));
            sonos.report(2, playingWithTitle(played, HOST + "/live?token=" + TOKEN));

            assertThat(response.getStatus()).isEqualTo(200);
            assertNothingShows(everythingVisible(events, log, response.getContentAsString()));
        } finally {
            subscriber.close();
        }
    }

    @Test
    void aStreamThatFailsShowsItsUrlNowhere() throws Exception {
        sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        RecordingSubscriber events = new RecordingSubscriber();
        Subscriber subscriber = store.subscribe(null, events);
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/stream"), BODY));

            assertThat(response.getContentAsString()).contains("unplayable");
            assertNothingShows(everythingVisible(events, log, response.getContentAsString()));
        } finally {
            subscriber.close();
        }
    }

    @Test
    void aStreamThatIsRefusedAtEnqueueShowsItsUrlNowhere() throws Exception {
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = mvc.perform(json(post("/v1/rooms/room_1/stream"),
                "{\"url\":\"http://" + HOST + "/live?token=" + TOKEN + "é\",\"title\":\"Radio\"}"))
                .andReturn().getResponse();

            assertThat(response.getStatus()).isEqualTo(400);
            assertThat(response.getContentAsString()).doesNotContain(TOKEN).doesNotContain(HOST);
            assertNothingShows(log.everythingFrom("org.gregochr"));
        }
    }

    private static final String OTHER_BODY = "{\"url\":\"http://other.example.com/next?token=n3xt-s3cr3t\","
        + "\"title\":\"Other\"}";
    private static final String PLAYED = "x-rincon-mp3radio://" + HOST + "/live?token=" + TOKEN;

    private void assertStateHides(List<String> texts) throws Exception {
        for (String text : texts) {
            sonos.report(1, playingWithTitle(PLAYED, text));
            String state = mvc.perform(get("/v1/state")).andReturn().getResponse().getContentAsString();
            assertThat(state).doesNotContain(TOKEN).doesNotContain(HOST).doesNotContain("/live");
        }
    }

    @Test
    void aReportBetweenTheStreamBeingLoadedAndItsPlayShowsNoPartOfTheAddress() throws Exception {
        RecordingSubscriber events = new RecordingSubscriber();
        Subscriber subscriber = store.subscribe(null, events);
        sonos.onCall(call -> {
            if (call.startsWith("playStream")) {
                sonos.report(1, playingWithTitle(PLAYED, HOST + "/live?token=" + TOKEN));
                sonos.report(1, playingWithTitle(PLAYED, "live?token=" + TOKEN));
            }
        });
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/stream"), BODY));

            assertNothingShows(everythingVisible(events, log, response.getContentAsString()));
        } finally {
            subscriber.close();
        }
    }

    @Test
    void aReportAfterAFailedPlayShowsNoPartOfTheAddress() throws Exception {
        sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        RecordingSubscriber events = new RecordingSubscriber();
        Subscriber subscriber = store.subscribe(null, events);
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/stream"), BODY));
            sonos.report(1, playingWithTitle(PLAYED, PLAYED));
            assertStateHides(List.of(HOST + "/live?token=" + TOKEN, "/live?token=" + TOKEN, "token=" + TOKEN,
                "Live: " + HOST.toUpperCase(Locale.ROOT) + "/LIVE?TOKEN=" + TOKEN));

            assertNothingShows(everythingVisible(events, log, response.getContentAsString()));
        } finally {
            subscriber.close();
        }
    }

    @Test
    void aReportWhileThePreviousStreamsMarkerIsStillInstalledShowsNoPartOfTheNewAddress() throws Exception {
        performAndWait(json(post("/v1/rooms/room_1/stream"), OTHER_BODY));
        sonos.failNext(Step.PLAY, 1, new CallResult.Refused<>(Refusal.UNPLAYABLE, 714, Step.PLAY));
        RecordingSubscriber events = new RecordingSubscriber();
        Subscriber subscriber = store.subscribe(null, events);
        try (LogCapture log = new LogCapture()) {
            MockHttpServletResponse response = performAndWait(json(post("/v1/rooms/room_1/stream"), BODY));
            assertStateHides(List.of(HOST + "/live?token=" + TOKEN, "not-a-scheme " + HOST,
                "live?token=" + TOKEN));

            assertNothingShows(everythingVisible(events, log, response.getContentAsString()));
        } finally {
            subscriber.close();
        }
    }
}
