package org.gregochr.home.sonos.upnp;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Refusal;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.CallsHarness;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.FakeSpeaker.Answer;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

class SonosFavouritesTest {

    private static final PlayerId PLAYER = CallsHarness.PLAYER;

    private CallsHarness harness;
    private FakeSpeaker speaker;
    private SonosCalls calls;

    @BeforeEach
    void start() {
        harness = new CallsHarness();
        speaker = harness.speaker();
        calls = harness.calls();
    }

    @AfterEach
    void stop() {
        harness.close();
    }

    private Deadline later() {
        return harness.later();
    }

    private static <T> T value(CallResult<T> result) {
        assertThat(result).isInstanceOf(CallResult.Ok.class);
        return ((CallResult.Ok<T>) result).value();
    }

    @Test
    void favouritesAreReadInPagesUntilTheTotalIsReached() throws Exception {
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page1.xml", 2, 3)));
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page2.xml", 1, 3)));

        List<Favourite> favourites = value(calls.favourites(PLAYER, later()));

        assertThat(favourites).extracting(Favourite::title).containsExactly("Favourite 1", "Favourite 2",
            "Favourite 3");
        assertThat(speaker.awaitRequest().body()).contains("<StartingIndex>0</StartingIndex>")
            .contains("<RequestedCount>100</RequestedCount>").contains("<ObjectID>FV:2</ObjectID>")
            .contains("<BrowseFlag>BrowseDirectChildren</BrowseFlag>");
        assertThat(speaker.awaitRequest().body()).contains("<StartingIndex>2</StartingIndex>");
        assertThat(speaker.requests()).hasSize(2);
    }

    @Test
    void favouritesStopAtFiveHundredAndAtAnEmptyPage() {
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(100), 100, 1000)));

        assertThat(value(calls.favourites(PLAYER, later()))).hasSize(500);
        assertThat(speaker.requests()).hasSize(5);

        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(0), 0, 1000)));
        assertThat(value(calls.favourites(PLAYER, later()))).isEmpty();
        assertThat(speaker.requests()).hasSize(6);
    }

    @Test
    void aPageThatAddsNothingEndsTheReadAfterOneCall() {
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(0), 1, 1_000_000_000)));

        assertThat(value(calls.favourites(PLAYER, later()))).isEmpty();
        assertThat(speaker.requests()).hasSize(1);
    }

    @Test
    void aSpeakerThatNeverRunsOutOfPagesIsStoppedAtFiveHundredFavourites() {
        speaker.always("Browse", new Answer(200, SoapAnswers.browseOf(didlOf(1), 1, 1_000_000_000)));

        assertThat(value(calls.favourites(PLAYER, later()))).hasSize(500);
        assertThat(speaker.requests()).hasSize(500);
    }

    @Test
    void aFailedPageGivesTheFailureAsItWas() {
        speaker.once("Browse", new Answer(200, SoapAnswers.browse("browse/favourites-page1.xml", 2, 3)));
        speaker.once("Browse", new Answer(500, Fixtures.text("soap/fault-501.xml")));

        assertThat(calls.favourites(PLAYER, later()))
            .isEqualTo(new CallResult.Refused<List<Favourite>>(Refusal.OTHER, 501, Step.BROWSE));
    }

    @Test
    void theLogsNeverCarryUrisMetadataAddressesOrPlayerIds() {
        speaker.answer("Browse", SoapAnswers.browse("browse/favourites-page1.xml", 2, 2));
        speaker.answer("GetZoneGroupState", Fixtures.text("soap/zone-group-state.xml"));
        speaker.answer("GetMediaInfo", Fixtures.text("soap/media-info.xml"));
        speaker.fail("Play", 500, Fixtures.text("soap/fault-714.xml"));
        speaker.answer(FakeSpeaker.get("/xml/device_description.xml"), Fixtures.text("device-description.xml"));
        List<String> logged;
        try (LogCapture log = new LogCapture()) {
            calls.favourites(PLAYER, later());
            calls.readTopology(PLAYER, later());
            calls.mediaInfo(PLAYER, later());
            calls.play(PLAYER, later());
            calls.deviceDescription(speaker.address(), later());
            calls.play(FakeIds.player(2), later());
            logged = new ArrayList<>(log.everything());
        }

        String all = String.join("\n", logged);
        assertThat(logged).anyMatch(line -> line.contains("action=Play") && line.contains(PLAYER.hashed()));
        assertThat(all).doesNotContain("RINCON").doesNotContain("x-sonos").doesNotContain("x-rincon")
            .doesNotContain("127.0.0.1").doesNotContain("DIDL").doesNotContain("192.0.2")
            .doesNotContain(String.valueOf(speaker.address().getPort())).doesNotContain("Lounge")
            .doesNotContain("Favourite");
    }

    private static String title(int number) {
        String tag = "dc:title";
        return "<" + tag + ">" + "Favourite " + number + "</" + tag + ">";
    }

    private static String didlOf(int count) {
        StringBuilder didl = new StringBuilder("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">");
        for (int i = 1; i <= count; i++) {
            didl.append("<item id=\"FV:2/").append(i).append("\">").append(title(i)).append("</item>");
        }
        return didl.append("</DIDL-Lite>").toString();
    }
}
