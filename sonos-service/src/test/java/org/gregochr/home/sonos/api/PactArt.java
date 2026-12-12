package org.gregochr.home.sonos.api;

import java.awt.image.BufferedImage;
import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.util.List;

import javax.imageio.ImageIO;

import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.state.StateStore;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeSonos;

/** The households the admin pact's art states arrange (STEP-8, 8d). */
final class PactArt {

    private static final String ART_URI = "/getaa?s=1&u=radio";
    private static final String DIDL_CLASS = "object.item.audioItem.audioBroadcast";

    private PactArt() {
    }

    /** The favourite {@code radio_one}, which carries an art reference. */
    static Favourite radioOneWithArt() {
        return new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY, "x-sonosapi-stream:1", "<DIDL/>",
            DIDL_CLASS, null, ART_URI);
    }

    /** What the lounge's speaker reports while it plays: a track whose art the speakers can fetch. */
    static PlayerReport playingWithArt() {
        return new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:1", SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track("Track A", "Artist A", "Album A"), new ArtRef("/getaa?s=2&u=lounge")), 20,
            false, false);
    }

    /** A favourite {@code radio_one} that carries an art reference, whose picture the speakers hold. */
    static void favouriteWithArt(FakeSonos sonos, StateStore store, RoomStates states) throws IOException {
        publish(sonos, store, states, radioOneWithArt());
        byte[] jpeg = onePixelJpeg();
        sonos.art().of(1, new ArtResult.Image(ImageType.JPEG, jpeg));
        sonos.art().of(2, new ArtResult.Image(ImageType.JPEG, jpeg));
    }

    /** A favourite {@code quiet_one} with no art reference. */
    static void favouriteWithoutArt(FakeSonos sonos, StateStore store, RoomStates states) {
        publish(sonos, store, states, new Favourite("FV:2/3", "Quiet One", FavouriteType.INSTANT_PLAY,
            "x-sonosapi-stream:3", "<DIDL/>", DIDL_CLASS, null, null));
    }

    private static void publish(FakeSonos sonos, StateStore store, RoomStates states, Favourite favourite) {
        List<Favourite> listed = List.of(favourite);
        sonos.favouritesAre(new CallResult.Ok<>(listed));
        PactHousehold.publish(sonos, store, true, "Lounge", "Bed1");
        states.favouritesLoaded(listed);
    }

    /** A real 1 by 1 JPEG, made now, so no image is kept in the repository. */
    private static byte[] onePixelJpeg() throws IOException {
        ByteArrayOutputStream out = new ByteArrayOutputStream();
        ImageIO.write(new BufferedImage(1, 1, BufferedImage.TYPE_INT_RGB), "jpg", out);
        return out.toByteArray();
    }
}
