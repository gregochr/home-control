package org.gregochr.home.sonos.room;

import static org.assertj.core.api.Assertions.assertThat;

import java.nio.charset.StandardCharsets;
import java.util.List;
import java.util.Map;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.Test;

/** A room's art view read straight from a catalogue, for the cases a household rarely makes. */
class ArtViewsTest {

    private static final ArtIds IDS = new ArtIds("0123456789abcdef0123456789abcdef"
        .getBytes(StandardCharsets.US_ASCII));
    private static final PlayerId PLAYER = FakeIds.player(1);

    private static Catalogue catalogueOf(boolean sleeping) {
        Catalogue.RoomEntry room = new Catalogue.RoomEntry(ResourceKey.of("lounge"), PLAYER.hashed(), PLAYER,
            "Lounge", "Model", 40, sleeping, false);
        return new Catalogue(List.of(room), List.of(), List.of(), List.of());
    }

    @Test
    void aSleepingRoomHasNoArtAndNoReferenceButStillItsPlayer() {
        RoomArtView view = ArtViews.of(catalogueOf(true), null, Map.of(), IDS, ResourceKey.of("lounge"));

        assertThat(view.id()).isNull();
        assertThat(view.reference()).isNull();
        assertThat(view.coordinator()).isEqualTo(PLAYER);
        assertThat(view.topology()).isNull();
        assertThat(view.toString()).isEqualTo("RoomArtView[hasArt=false]");
    }

    @Test
    void aRoomThatIsNotInTheCatalogueHasNoView() {
        assertThat(ArtViews.of(catalogueOf(false), null, Map.of(), IDS, ResourceKey.of("nowhere"))).isNull();
    }

    @Test
    void aViewWithAnIdSaysSoInAStringAndNothingMore() {
        RoomArtView view = new RoomArtView(IDS.of(new ArtRef("/getaa?s=1")), new ArtRef("/getaa?s=1"), PLAYER, null);

        assertThat(view.toString()).isEqualTo("RoomArtView[hasArt=true]");
    }
}
