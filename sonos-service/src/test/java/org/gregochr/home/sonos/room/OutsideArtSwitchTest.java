package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Discovery;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.HouseholdChoice;
import org.gregochr.home.sonos.device.HouseholdStatus;
import org.gregochr.home.sonos.device.OutsideHost;
import org.gregochr.home.sonos.device.OutsideMode;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;
import org.gregochr.home.sonos.testing.Topologies;
import org.junit.jupiter.api.Test;

/**
 * Whether a reference has an art id in room state and in the catalogue under {@code sonos.art.outside} (ADR-0032): the
 * switch decides it in both places, so a reference that is refused has a null id and never an id that answers 404.
 */
class OutsideArtSwitchTest {

    private static final String URL = "https://art.example.com/a.png";
    private static final byte[] KEY = "0123456789abcdef0123456789abcdef".getBytes(StandardCharsets.US_ASCII);
    private static final ResourceId ROOM_1 = SonosKinds.room(ResourceKey.of("room_1"));
    private static final HouseholdStatus FOUND = new HouseholdStatus(Discovery.SSDP, HouseholdChoice.CHOSEN,
        List.of(), null, 0, false, false);

    private static ArtRules listed(String host) {
        return new ArtRules(OutsideMode.LISTED, Set.of(new OutsideHost(host)));
    }

    private static String roomArt(ArtRules rules, String uri) {
        FakeSonos sonos = new FakeSonos();
        RecordingReports sink = new RecordingReports();
        RoomStates states = new RoomStates(sonos, sink, TestSettings.defaults(), new HouseholdLocks().stateLock(),
            new ArtIds(KEY, rules));
        sonos.addListener(states);
        states.start();
        sonos.publish(Topologies.of(1, 1));
        sonos.report(1, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null,
            null, new TrackState.Present(new Track("Title", "Artist", "Album"), new ArtRef(uri)), 25, false, false));
        return ((RoomState) sink.latest().get(ROOM_1)).art();
    }

    private static String favouriteArt(ArtRules rules, String uri) {
        Favourite favourite = new Favourite("FV:1", "Radio", FavouriteType.INSTANT_PLAY, "x-test:fv", "<DIDL/>",
            "object.item", null, uri);
        CatalogueBuilder.Inputs inputs = new CatalogueBuilder.Inputs(Topologies.of(1, 1), List.of(favourite),
            Map.of(), FOUND, Catalogue.EMPTY, new ArtIds(KEY, rules));
        return CatalogueBuilder.build(inputs, TestSettings.defaults()).favourites().getFirst().art();
    }

    @Test
    void anOutsideReferenceHasAnIdUnderAnyAndUnderListedWithItsHost() {
        assertThat(roomArt(ArtRules.defaults(), URL)).matches("[0-9a-f]{16}");
        assertThat(roomArt(listed("art.example.com"), URL)).matches("[0-9a-f]{16}");
        assertThat(favouriteArt(ArtRules.defaults(), URL)).matches("[0-9a-f]{16}");
        assertThat(favouriteArt(listed("art.example.com"), URL)).matches("[0-9a-f]{16}");
    }

    @Test
    void anOutsideReferenceHasNoIdWhenOffWhenNotListedAndWhenListedWithNoHosts() {
        ArtRules off = new ArtRules(OutsideMode.OFF, Set.of());
        ArtRules none = new ArtRules(OutsideMode.LISTED, Set.of());

        assertThat(roomArt(off, URL)).isNull();
        assertThat(roomArt(listed("other.example.com"), URL)).isNull();
        assertThat(roomArt(none, URL)).isNull();
        assertThat(favouriteArt(off, URL)).isNull();
        assertThat(favouriteArt(listed("other.example.com"), URL)).isNull();
        assertThat(favouriteArt(none, URL)).isNull();
    }

    @Test
    void aSpeakerPathHasAnIdWhateverTheSwitch() {
        ArtRules off = new ArtRules(OutsideMode.OFF, Set.of());

        assertThat(roomArt(off, "/getaa?s=1&u=x")).matches("[0-9a-f]{16}");
        assertThat(favouriteArt(off, "/getaa?s=1&u=x")).matches("[0-9a-f]{16}");
    }

    @Test
    void theIdsOfOneReferenceAreTheSameInStateAndTheCatalogue() {
        assertThat(roomArt(ArtRules.defaults(), URL)).isEqualTo(favouriteArt(ArtRules.defaults(), URL));
    }

    @Test
    void theIdsHoldTheirRulesAndRefuseNone() {
        ArtRules rules = listed("art.example.com");

        assertThat(new ArtIds(KEY, rules).rules()).isEqualTo(rules);
        assertThat(new ArtIds(KEY).rules()).isEqualTo(ArtRules.defaults());
        assertThat(ArtIds.random(rules).rules()).isEqualTo(rules);
        assertThatThrownBy(() -> new ArtIds(KEY, null))
            .isInstanceOf(NullPointerException.class);
    }
}
