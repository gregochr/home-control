package org.gregochr.home.sonos.upnp.link;

import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.ParameterizedTest;
import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.LogCapture;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.LastChangeParser;
import org.gregochr.home.sonos.upnp.TransportStates;
import org.junit.jupiter.api.Test;

class EventProcessorTest {

    private static final PlayerId PLAYER = FakeIds.player(1);
    private static final LinkKey AV = new LinkKey(PLAYER, EventService.AV_TRANSPORT);
    private static final LinkKey RC = new LinkKey(PLAYER, EventService.RENDERING_CONTROL);
    private static final LinkKey ZONE = new LinkKey(PLAYER, EventService.ZONE_GROUP_TOPOLOGY);
    private static final LinkKey CONTENT = new LinkKey(PLAYER, EventService.CONTENT_DIRECTORY);

    private final List<PlayerReport> reports = new ArrayList<>();
    private final List<String> calls = new ArrayList<>();
    private final List<LinkKey> fullReads = new ArrayList<>();
    private final AppliedCounters applied = new AppliedCounters();
    private final LastTold told = new LastTold();
    private final ListenerHub hub = new ListenerHub(Runnable::run);
    private final EventProcessor processor = new EventProcessor(new LastChangeParser(new TransportStates()), hub,
        applied, told, new Sources(hub, new TopologyCache(topology -> { })), fullReads::add);

    EventProcessorTest() {
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
                calls.add("topology");
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
                reports.add(report);
            }

            @Override
            public void sourceLost(PlayerId player, EventService service) {
                calls.add("lost " + service);
            }

            @Override
            public void favouritesChanged() {
                calls.add("favourites");
            }

            @Override
            public void statusChanged(PlayerId player) {
                calls.add("status");
            }

            @Override
            public void householdChanged() {
                calls.add("household");
            }
        });
    }

    private static Lane.Event event(String body) {
        return new Lane.Event("uuid:FAKE-SID-1", 1, body);
    }

    private static String propertySet(String variable, String value) {
        return "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><" + variable + ">"
            + SoapAnswers.escape(value) + "</" + variable + "></e:property></e:propertyset>";
    }

    @Test
    void anAvTransportLastChangeBecomesAReportIsCountedAndRemembered() {
        processor.handle(AV, event(Fixtures.text("propertyset/propertyset-lastchange.xml")));
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).transport()).isEqualTo(TransportState.PLAYING);
        assertThat(applied.get(AV)).isEqualTo(1);
        assertThat(told.transport(PLAYER)).isEqualTo(TransportState.PLAYING);
    }

    @Test
    void aRenderingControlLastChangeBecomesAVolumeReport() {
        processor.handle(RC, event(propertySet("LastChange", Fixtures.text("lastchange/rendering-volume.xml"))));
        assertThat(reports).hasSize(1);
        assertThat(reports.get(0).volume()).isEqualTo(25);
        assertThat(told.volume(PLAYER)).isEqualTo(25);
        assertThat(applied.get(RC)).isEqualTo(1);
    }

    /**
     * Neither of a subscription that is not live nor of a player that cannot be heard. Only the first is a loss to
     * count here: a later event says only what changed, so nothing else would say that something was missed.
     */
    @ParameterizedTest
    @CsvSource({"false,true,true", "true,false,false"})
    void theWordsOfASourceThatIsNotToBeHeardGiveValuesAndAreNotStoodBy(boolean live, boolean usable,
            boolean counted) {
        Sources sources = new Sources(hub, new TopologyCache(topology -> { }));
        sources.liveness(key -> live);
        sources.readsFrom(() -> true, player -> usable);
        EventProcessor lapsed = new EventProcessor(new LastChangeParser(new TransportStates()), hub, applied, told,
            sources, fullReads::add);

        List<PlayerReport> old = new ArrayList<>();
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void playerReport(PlayerId player, PlayerReport report) {
            }

            @Override
            public void oldPlayerReport(PlayerId player, PlayerReport report) {
                old.add(report);
            }
        });

        lapsed.handle(AV, event(Fixtures.text("propertyset/propertyset-lastchange.xml")));

        assertThat(old).hasSize(1);
        assertThat(sources.unheard(AV)).isEqualTo(counted);
    }

    /**
     * The subscription ended and the loss is counted already, with this event received since: nothing counts it again,
     * and what the event names is still not stood by.
     */
    @Test
    void anEventUnderAnEndedSubscriptionIsOldWordsThoughItsLossIsCountedAlready() {
        Sources sources = new Sources(hub, new TopologyCache(topology -> { }));
        sources.liveness(key -> false);
        sources.readsFrom(() -> true, player -> true);
        sources.lost(AV);
        EventProcessor lapsed = new EventProcessor(new LastChangeParser(new TransportStates()), hub, applied, told,
            sources, fullReads::add);
        List<PlayerReport> old = new ArrayList<>();
        hub.add(new DeviceListener() {
            @Override
            public void topologyChanged(Topology topology) {
            }

            @Override
            public void oldPlayerReport(PlayerId player, PlayerReport report) {
                old.add(report);
            }
        });

        lapsed.handle(AV, new Lane.Event("uuid:FAKE-SID-1", 1,
            event(Fixtures.text("propertyset/propertyset-lastchange.xml")).body(), sources.losses(AV)));

        assertThat(old).hasSize(1);
    }

    @Test
    void anEventWithNoLastChangeDoesNothing() {
        processor.handle(AV, event(propertySet("Other", "x")));
        assertThat(reports).isEmpty();
        assertThat(applied.get(AV)).isZero();
        assertThat(fullReads).isEmpty();
    }

    @Test
    void aLastChangeThatCannotBeParsedIsLoggedBySizeAndScheduledForAFullRead() {
        try (LogCapture log = new LogCapture(EventProcessor.class)) {
            processor.handle(AV, event(propertySet("LastChange", "<<not xml")));
            assertThat(log.messages()).hasSize(1);
            assertThat(log.messages().get(0)).startsWith("A LastChange was rejected");
            assertThat(log.everything()).noneMatch(line -> line.contains("not xml"));
        }
        assertThat(fullReads).containsExactly(AV);
        assertThat(reports).isEmpty();
        assertThat(applied.get(AV)).isZero();
    }

    @Test
    void aZoneGroupEventIsOnlyATriggerForATopologyRead() {
        processor.handle(ZONE, event(Fixtures.text("propertyset/propertyset-zonegroup.xml")));
        assertThat(fullReads).containsExactly(ZONE);
        assertThat(calls).isEmpty();
        assertThat(reports).isEmpty();
    }

    @Test
    void aContentDirectoryEventNamingTheFavouritesTellsTheListeners() {
        processor.handle(CONTENT, event(Fixtures.text("propertyset/propertyset-contentdirectory.xml")));
        assertThat(calls).containsExactly("favourites");
        processor.handle(CONTENT, event(propertySet("FavoritesUpdateID", "RINCON,1")));
        processor.handle(CONTENT, event(propertySet("ContainerUpdateIDs", "A:1,FV:2")));
        assertThat(calls).containsExactly("favourites", "favourites", "favourites");
    }

    @Test
    void aContentDirectoryEventNamingOtherContainersIsIgnored() {
        processor.handle(CONTENT, event(propertySet("ContainerUpdateIDs", "FV:20,SQ:2")));
        processor.handle(CONTENT, event(propertySet("Other", "FV:2")));
        assertThat(calls).isEmpty();
    }

    @Test
    void aBodyThatIsRejectedIsLoggedBySizeAndScheduledForAFullReadAndTheNextEventStillWorks() {
        try (LogCapture log = new LogCapture(EventProcessor.class)) {
            processor.handle(AV, event(Fixtures.text("attacks/doctype-no-entities.xml")));
            assertThat(log.messages()).hasSize(1);
            assertThat(log.messages().get(0)).startsWith("A NOTIFY body was rejected");
        }
        assertThat(fullReads).containsExactly(AV);
        processor.handle(AV, event(Fixtures.text("propertyset/propertyset-lastchange.xml")));
        assertThat(reports).hasSize(1);
    }

    @Test
    void aLanesSinkAppliesEventsAndTurnsAGapIntoAFullRead() {
        Lane.Sink sink = processor.sinkFor(AV);
        sink.apply(event(Fixtures.text("propertyset/propertyset-lastchange.xml")));
        assertThat(reports).hasSize(1);
        sink.gap();
        assertThat(fullReads).containsExactly(AV);
        assertThat(calls).as("what only events say may have been missed").contains("lost AV_TRANSPORT");
    }

    @Test
    void whatIsLostOfTheRenderingControlTakesNothingFromWhatIsPlayed() {
        processor.sinkFor(RC).gap();

        assertThat(fullReads).containsExactly(RC);
        assertThat(calls).containsExactly("lost RENDERING_CONTROL");
    }

    @Test
    void anEventNeverMarksAPlayerOnlineOrChangesTheHousehold() {
        processor.handle(AV, event(Fixtures.text("propertyset/propertyset-lastchange.xml")));
        processor.handle(CONTENT, event(Fixtures.text("propertyset/propertyset-contentdirectory.xml")));
        assertThat(calls).doesNotContain("status", "household", "topology");
    }
}
