package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.EnumSet;
import java.util.List;
import java.util.Map;
import java.util.concurrent.TimeUnit;
import java.util.function.Consumer;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.testing.ZoneXml;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;

/**
 * A loss is counted in one step and told to the listeners in a later one (ADR-0045). What is taken off the hub's
 * queue, a browse or a command's own read, can come between the two: it is not stood by for that.
 */
@Timeout(value = 2, unit = TimeUnit.MINUTES, threadMode = Timeout.ThreadMode.SEPARATE_THREAD)
class LossCountedNotToldTest {

    private static final List<Favourite> CHANGED = List.of(new Favourite("FV:2/9", "Invented",
        FavouriteType.INSTANT_PLAY, "x-uri:invented", "", "", "", null));

    private final LossRig rig = new LossRig();

    /** The room is heard from: what follows takes a word away again. */
    @BeforeEach
    void heardFrom() {
        LossSpeaker.sendsFirstEvents(rig.speaker, rig.link.eventPort(), "uuid:FAKE-SID-1", "1", 20,
            EnumSet.of(EventService.AV_TRANSPORT, EventService.RENDERING_CONTROL));
        Eventually.await("the first events to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
    }

    @AfterEach
    void stop() {
        rig.close();
    }

    /** Stops the hub before its next call: what the link tells from here on waits. */
    private void holdTheHub() {
        rig.gate.holdAfter(0);
        rig.link.householdChanged();
        rig.gate.assertHeld(1);
    }

    /** An event of the service that is not the next one: a gap, so the source is counted lost. */
    private void gap(EventService service, String fixture) {
        String body = Fixtures.text(fixture).strip();
        assertThat(LossSpeaker.post(rig.speaker, rig.link.eventPort(), service, "uuid:FAKE-SID-1", 5,
            body.length(), body)).isEqualTo(200);
        Eventually.await("the event to be handed over", rig.link::listenerIdle);
        rig.gate.drain();
    }

    private long browses() {
        return rig.speaker.requests().stream()
            .filter(request -> request.headers().getOrDefault("soapaction", "").contains("#Browse")).count();
    }

    @Test
    void aListBrowsedAcrossALossThatIsNotToldYetIsShownAndNotStoodBy() {
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
        Consumer<CallResult<List<Favourite>>> browse =
            rig.states.favourites().reading(rig.link::browsedUnderALiveSubscription,
            rig.link::favouritesLosses,
                rig.link::favouritesHeard, rig.link::favouritesRead);
        holdTheHub();
        gap(EventService.CONTENT_DIRECTORY, "propertyset/propertyset-contentdirectory.xml");

        browse.accept(new CallResult.Ok<>(CHANGED));

        assertThat(rig.room().unknown().names()).contains("favourite");
        assertThat(rig.home().unknown().names()).contains("unresolved");

        long before = browses();
        rig.gate.runNext();
        assertThat(browses()).as("the loss, once told, asks for a read").isGreaterThan(before);
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
    }

    @Test
    void aBrowseBegunAfterALossThatIsNotToldYetIsNotStoodByUntilItIsTold() {
        holdTheHub();
        gap(EventService.CONTENT_DIRECTORY, "propertyset/propertyset-contentdirectory.xml");
        Consumer<CallResult<List<Favourite>>> browse =
            rig.states.favourites().reading(rig.link::browsedUnderALiveSubscription, rig.link::favouritesLosses,
                rig.link::favouritesHeard, rig.link::favouritesRead);

        browse.accept(new CallResult.Ok<>(CHANGED));

        assertThat(rig.room().unknown().names()).contains("favourite");
        assertThat(rig.home().unknown().names()).contains("unresolved");
        rig.gate.runNext();
        assertThat(rig.room().unknown().names()).doesNotContain("favourite");
        assertThat(rig.home().unknown().names()).doesNotContain("unresolved");
    }

    @Test
    void aGroupingReadAgainBeforeItsLossIsToldIsNotStoodByUntilItIs() {
        int port = rig.speaker.address().getPort();
        rig.speaker.answer("GetZoneGroupState", ZoneXml.answer(Map.of(1, port, 2, port), 1, 2));
        holdTheHub();
        // the full read the loss asks for finds the second player, and makes up for the loss before it is told
        gap(EventService.ZONE_GROUP_TOPOLOGY, "propertyset/propertyset-zonegroup.xml");

        rig.states.statusChanged(FakeIds.player(1));

        assertThat(rig.home().playersFound()).isEqualTo(2);
        assertThat(rig.home().unknown().names()).contains("playersFound");
        assertThat(rig.room().unknown().names()).contains("coordinator", "members");
        rig.gate.runNext();
        assertThat(rig.home().unknown().names()).doesNotContain("playersFound");
        assertThat(rig.room().unknown().names()).doesNotContain("coordinator", "members");
    }

    @Test
    void aPlayerReadAgainBeforeItsLossIsToldShowsOnlyWhatWasHeldAndStandsByNoneOfIt() {
        String shown = rig.roomShown();
        long reads = transportReads();
        rig.speaker.answer("GetTransportInfo", Fixtures.text("soap/transport-info.xml")
            .replace(">PLAYING<", ">STOPPED<"));
        holdTheHub();
        gap(EventService.AV_TRANSPORT, "propertyset/propertyset-lastchange.xml");

        rig.states.statusChanged(FakeIds.player(1));

        assertThat(transportReads()).as("read again since the loss").isGreaterThan(reads);
        assertThat(rig.roomShown()).isEqualTo(shown);
        assertThat(rig.room().unknown().names()).contains("playback", "source", "track");
        rig.gate.runNext();
        assertThat(rig.roomShown()).isNotEqualTo(shown);
        assertThat(rig.room().unknown().names()).doesNotContain("playback");
    }

    private long transportReads() {
        return rig.speaker.requests().stream()
            .filter(request -> request.headers().getOrDefault("soapaction", "").contains("#GetTransportInfo"))
            .count();
    }

    @Test
    void aCommandsReadOfTheGroupingPublishedAcrossALossThatIsNotToldYetIsNotStoodBy() {
        assertThat(rig.room().unknown().names()).doesNotContain("members");
        int port = rig.speaker.address().getPort();
        // the second player has joined the first: one group, where the command's read finds two members
        rig.speaker.answer("GetZoneGroupState", SoapAnswers.zoneGroupState(ZoneXml
            .document(Map.of(1, port, 2, port), 1, 2).replace("</ZoneGroup><ZoneGroup Coordinator=\""
                + FakeIds.PLAYERS.get(1) + "\" ID=\"" + FakeIds.PLAYERS.get(1) + ":1\">", "")));
        holdTheHub();
        Topology read = switch (rig.link.transport().readTopology(FakeIds.player(1),
            Deadline.after(rig.clock.ticker(), TestPatience.SOCKET))) {
            case CallResult.Ok<Topology> ok -> ok.value();
            case CallResult.Failure<Topology> failure -> throw new AssertionError(failure);
        };
        // the read the loss asks for gets no answer, so nothing has read the grouping since
        rig.speaker.always("GetZoneGroupState", new FakeSpeaker.Reset());
        gap(EventService.ZONE_GROUP_TOPOLOGY, "propertyset/propertyset-zonegroup.xml");

        assertThat(read.players()).hasSize(2);
        rig.states.applyTopology(read);

        assertThat(rig.room().members()).hasSize(2);
        assertThat(rig.room().unknown().names()).contains("coordinator", "members");
        assertThat(rig.home().unknown().names()).contains("playersFound", "unresolved");
    }
}
