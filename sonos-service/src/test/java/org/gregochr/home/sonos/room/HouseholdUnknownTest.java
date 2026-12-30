package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.state.Known;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import java.util.Set;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** What the household's state says it does not know, from before the first topology on. */
class HouseholdUnknownTest {

    private final FakeSonos sonos = new FakeSonos();
    private final RecordingReports sink = new RecordingReports();
    private RoomStates states;

    @BeforeEach
    void start() {
        states = new RoomStates(sonos, sink, TestSettings.defaults(), StateLock.plain());
        sonos.addListener(states);
        states.start();
    }

    private HomeState home() {
        return (HomeState) sink.latest().get(SonosKinds.HOME);
    }

    private void household(Discovery discovery, String chosen, Known<Boolean> silence, boolean searched) {
        sonos.household(new HouseholdStatus(discovery, HouseholdChoice.CHOSEN, List.of(), chosen, 0, silence, false,
            searched));
        sonos.householdChanged();
    }

    @Test
    void beforeAnythingEveryMemberIsUnknown() {
        household(Discovery.NONE, null, Known.unknown(), false);

        assertThat(home().unknown().names()).containsExactly("apiDisabled", "discovery", "eventsSilent", "id",
            "online", "playersFound", "relay", "unresolved");
    }

    @Test
    void aSpeakerFoundWhoseTopologyCannotBeReadSettlesOnlyHowItWasLookedFor() {
        household(Discovery.SSDP, "h", Known.unknown(), true);
        states.relayStatus("off");

        assertThat(home().unknown().names()).containsExactly("apiDisabled", "eventsSilent", "id", "online",
            "playersFound", "unresolved");
    }

    @Test
    void theRelayIsUnknownUntilItsFirstStatusAndSilenceUntilThereIsASubscription() {
        household(Discovery.SSDP, "h", Known.unknown(), true);
        assertThat(home().unknown().names()).contains("relay", "eventsSilent");

        states.relayStatus("off");
        household(Discovery.SSDP, "h", Known.of(false), true);

        assertThat(home().unknown().names()).doesNotContain("relay", "eventsSilent");
    }

    @Test
    void aSpeakerThatIsOfflineDoesNotHoldTheHouseholdUnknown() {
        sonos.status(1, new PlayerStatus(true, false));
        sonos.status(2, new PlayerStatus(Known.of(false), Known.unknown()));
        sonos.publish(Topologies.of(1, 1, 2));
        household(Discovery.SSDP, "h", Known.of(false), true);

        assertThat(home().unknown().names()).doesNotContain("online", "apiDisabled", "playersFound", "id");
        assertThat(home().online()).isTrue();
    }

    @Test
    void withNoSpeakerAnsweringItsApiWhetherAnyRefusesIsUnknown() {
        sonos.status(1, new PlayerStatus(Known.of(false), Known.unknown()));
        sonos.publish(Topologies.of(1, 1));
        household(Discovery.SSDP, "h", Known.of(false), true);

        assertThat(home().unknown().names()).contains("apiDisabled").doesNotContain("online");
    }

    @Test
    void aLossMarksOnlyWhatItSaysWasLost() {
        states.favouritesLoaded(List.of());
        sonos.publish(Topologies.of(1, 1));
        household(Discovery.SSDP, "h", Known.of(false), true);
        assertThat(home().unknown().names()).doesNotContain("playersFound", "unresolved");

        states.lost(new Losses(Set.of(new Losses.Source(FakeIds.player(1), EventService.AV_TRANSPORT)), false,
            false));
        assertThat(home().unknown().names()).doesNotContain("playersFound", "unresolved");

        states.lost(new Losses(Set.of(), false, true));
        assertThat(home().unknown().names()).contains("unresolved").doesNotContain("playersFound");

        states.lost(new Losses(Set.of(), true, false));
        assertThat(home().unknown().names()).contains("playersFound", "unresolved");
    }

    @Test
    void aTopologyNumberedAsTheLossWasMakesItUp() {
        sonos.publish(Topologies.of(5, 1, 2));
        household(Discovery.SSDP, "h", Known.of(false), true);
        states.topologyLost(6);
        assertThat(home().unknown().names()).contains("playersFound");
        assertThat(room().unknown().names()).contains("coordinator");

        sonos.publish(Topologies.of(6, 1, 2));
        states.topologyLost(6);

        assertThat(home().unknown().names()).doesNotContain("playersFound");
        assertThat(room().unknown().names()).doesNotContain("coordinator");
    }

    @Test
    void theRelaysStatusSaidTwiceIsReportedOnce() {
        states.relayStatus("off");
        int reported = sink.reports().size();

        states.relayStatus("off");

        assertThat(sink.reports()).hasSize(reported);
    }

    @Test
    void aRoomThatLeadsItselfStillSaysWhatItPlaysWhenTheGroupingIsLost() {
        sonos.publish(Topologies.of(5, 1));
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-fake:one", SourceKind.RADIO, "", null, null,
            TrackState.CLEARED, null, null, null));

        states.topologyLost(6);

        assertThat(room().unknown().names()).contains("coordinator").doesNotContain("playback", "source");
    }

    private RoomState room() {
        return (RoomState) sink.latest().get(SonosKinds.room(ResourceKey.of("room_1")));
    }
}
