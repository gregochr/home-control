package org.gregochr.home.sonos.art;

import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.List;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.ImageType;
import org.gregochr.home.platform.core.testing.ManualTicker;
import org.gregochr.home.platform.core.testing.TestPatience;
import org.gregochr.home.sonos.command.HouseholdLocks;
import org.gregochr.home.sonos.room.ArtIds;
import org.gregochr.home.sonos.device.ArtRef;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.ArtRules;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.PlayerReport;
import org.gregochr.home.sonos.device.SourceKind;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.Track;
import org.gregochr.home.sonos.device.TrackState;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RoomStates;
import org.gregochr.home.sonos.testing.FakeOutsideArt;
import org.gregochr.home.sonos.testing.FakeSonos;
import org.gregochr.home.sonos.testing.Images;
import org.gregochr.home.sonos.testing.RecordingReports;
import org.gregochr.home.sonos.testing.TestSettings;

/** The art service over the real assembler and the in-memory speakers, with a ticker the test moves. */
final class ArtRig {

    static final ArtResult.Image PNG = new ArtResult.Image(ImageType.PNG, Images.png(300, 300));
    static final ArtResult.Image JPEG = new ArtResult.Image(ImageType.JPEG, Images.jpeg(300, 300));
    static final ArtRequest ANY = new ArtRequest(null, mediaType -> true);

    final FakeSonos sonos = new FakeSonos();
    final FakeOutsideArt outside = new FakeOutsideArt();
    final ManualTicker ticker = new ManualTicker();
    final RoomStates states;
    final ArtService art;

    /** A household where each numbered player is a room of its own. */
    ArtRig(ArtLimits limits, Topology topology) {
        this(limits, topology, ArtRules.defaults());
    }

    /** A household where each numbered player is a room of its own, under these art rules. */
    ArtRig(ArtLimits limits, Topology topology, ArtRules rules) {
        this(limits, topology, rules, rules);
    }

    /**
     * A household where state and the catalogue decide which references have art under one set of rules and the art
     * service under another, as when the setting was changed after ids were issued.
     */
    ArtRig(ArtLimits limits, Topology topology, ArtRules stateRules, ArtRules serviceRules) {
        states = new RoomStates(sonos, new RecordingReports(), TestSettings.defaults(),
            new HouseholdLocks().stateLock(), new ArtIds("0123456789abcdef0123456789abcdef"
            .getBytes(StandardCharsets.US_ASCII), stateRules));
        sonos.addListener(states);
        states.start();
        sonos.publish(topology);
        art = new ArtService(states, sonos, sonos.art(), outside, serviceRules, limits, ticker);
    }

    /** Limits that never wait for a slot, so a test is not about time. */
    static ArtLimits limits(int slots, int slotsPerPlayer, int waiters) {
        return limits(slots, slotsPerPlayer, waiters, Duration.ZERO);
    }

    /** Limits with this wait for a slot. */
    static ArtLimits limits(int slots, int slotsPerPlayer, int waiters, Duration slotWait) {
        return new ArtLimits(slotWait, TestPatience.SOCKET, slots, slotsPerPlayer, waiters, 64,
            16L * 1024 * 1024, Duration.ofMinutes(10), Duration.ofSeconds(60), Duration.ofSeconds(10));
    }

    static ArtLimits limits() {
        return limits(4, 1, 16);
    }

    /** Makes a player report that it plays a track with this art (null for none). */
    void plays(int player, String artUri) {
        sonos.report(player, new PlayerReport(TransportState.PLAYING, "x-sonosapi-stream:" + player,
            SourceKind.RADIO, null, null, null,
            new TrackState.Present(new Track("Title", "Artist", "Album"), artUri == null ? null : new ArtRef(artUri)),
            25, false, false));
    }

    /** Loads one favourite with this art and returns its key. */
    String favourite(String title, String artUri) {
        states.favouritesLoaded(List.of(new Favourite("FV:1", title, FavouriteType.INSTANT_PLAY, "x-test:fv",
            "<DIDL/>", "object.item", null, artUri)));
        return states.catalogue().favourites().get(0).key().value();
    }

    /** The id of a room's art as the state shows it. */
    String idOf(int room) {
        return states.roomArt(ResourceKey.of("room_" + room)).orElseThrow().id();
    }

    ArtOutcome room(int room) {
        return art.room("room_" + room, ANY);
    }
}
