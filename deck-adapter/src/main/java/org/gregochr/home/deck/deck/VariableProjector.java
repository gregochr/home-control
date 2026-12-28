package org.gregochr.home.deck.deck;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.deck.events.HueGroupView;
import org.gregochr.home.deck.events.HueHomeView;
import org.gregochr.home.deck.events.MusicEntryView;
import org.gregochr.home.deck.events.MusicHomeView;
import org.gregochr.home.deck.events.ServiceName;
import org.gregochr.home.deck.events.SonosHomeView;
import org.gregochr.home.deck.events.SonosRoomView;
import org.gregochr.home.deck.events.View;
import org.gregochr.home.platform.core.ResourceKey;

/**
 * Turns one service's mirror into the values of its Companion variables (STEP-5 5b, "Values"). It is pure: the same
 * views always give the same values, so the pusher can dedupe by comparing them. Where a field belongs to a command
 * family the deck shows the <em>intent</em>, the family's value in {@code desired} when there is one, else
 * {@code reported}; fields with no family (playback, track, online) are reported only. A configured room, zone or
 * scene the mirror lacks is unknown: its {@code 1}/{@code 0} variables are {@code 0} and its others empty. A music
 * entry is different: what a button plays is never cleared unless the entry has been removed (see {@link #music}).
 */
public final class VariableProjector {

    private static final String BRIDGE = "bridge/home";
    private static final String HOUSEHOLD = "household/home";
    private static final String LIBRARY = "library/home";
    private static final String ENTRIES = "entries/";
    private static final String LIST_OK = "ok";
    private static final String ROOMS = "rooms/";
    private static final String ZONES = "zones/";
    private static final String PLAYING = "PLAYING";
    private static final String TRANSITIONING = "TRANSITIONING";
    private static final String EMPTY = "";
    private static final String ARTIST_TITLE_SEPARATOR = " – ";

    private final DeckLayout layout;

    /**
     * Creates a projector for a layout.
     *
     * @param layout which resources the deck shows
     */
    public VariableProjector(DeckLayout layout) {
        this.layout = layout;
    }

    /**
     * Projects the Hue variables.
     *
     * @param views Hue's mirrored resources by path
     * @return the value of {@code hue_online}, each configured room's and zone's variables and each scene's
     */
    public Map<String, String> hue(Map<String, View> views) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(VariableNames.online(ServiceName.HUE),
            Formats.bool(views.get(BRIDGE) instanceof HueHomeView home && Boolean.TRUE.equals(home.online())));
        for (String key : layout.hueRooms()) {
            HueGroupView group = group(views, ROOMS + key);
            values.put(VariableNames.hueRoomOn(key), on(group));
            values.put(VariableNames.hueRoomBrightness(key), brightness(group));
        }
        for (String key : layout.hueZones()) {
            HueGroupView group = group(views, ZONES + key);
            values.put(VariableNames.hueZoneOn(key), on(group));
            values.put(VariableNames.hueZoneBrightness(key), brightness(group));
        }
        for (String key : layout.hueScenes()) {
            values.put(VariableNames.hueSceneActive(key), Formats.bool(sceneActive(views, key)));
        }
        return values;
    }

    /**
     * Projects the Sonos variables.
     *
     * @param views Sonos's mirrored resources by path
     * @return the value of {@code sonos_online} and each configured room's variables
     */
    public Map<String, String> sonos(Map<String, View> views) {
        Map<String, String> values = new LinkedHashMap<>();
        values.put(VariableNames.online(ServiceName.SONOS),
            Formats.bool(views.get(HOUSEHOLD) instanceof SonosHomeView home && Boolean.TRUE.equals(home.online())));
        for (String key : layout.sonosRooms()) {
            SonosRoomView room = views.get(ROOMS + key) instanceof SonosRoomView view ? view
                : SonosRoomView.UNKNOWN;
            boolean usable = usable(room.online(), room.gone());
            values.put(VariableNames.sonosRoomOnline(key), Formats.bool(usable));
            values.put(VariableNames.sonosRoomPlaying(key), Formats.bool(usable && playing(room)));
            values.put(VariableNames.sonosRoomGrouped(key), Formats.bool(usable && grouped(room)));
            values.put(VariableNames.sonosRoomMuted(key), Formats.bool(usable && muted(room)));
            values.put(VariableNames.sonosRoomVolume(key), usable ? volume(room) : EMPTY);
            values.put(VariableNames.sonosRoomTrack(key), usable ? track(room) : EMPTY);
            values.put(VariableNames.sonosRoomFavourite(key), usable ? favourite(room) : EMPTY);
            values.put(VariableNames.sonosRoomItem(key), usable ? item(room) : EMPTY);
        }
        return values;
    }

    /**
     * Projects the music variables. An entry that can be read whole gives its three variables. An entry that is
     * absent or gone while the list is {@code ok} has been removed, and its three are emptied. In every other case
     * they are left out, so Companion keeps what it holds: a list that is not {@code ok} says nothing about what has
     * been removed, and an entry that cannot be read is not one that has gone.
     *
     * @param views the music service's mirrored resources by path
     * @return the value of {@code music_online} and the variables of the entries that may be written
     */
    public Map<String, String> music(Map<String, View> views) {
        Map<String, String> values = new LinkedHashMap<>();
        MusicHomeView home = views.get(LIBRARY) instanceof MusicHomeView view ? view : new MusicHomeView(null, null);
        values.put(VariableNames.online(ServiceName.MUSIC), Formats.bool(Boolean.TRUE.equals(home.online())));
        for (String key : layout.musicEntries()) {
            MusicEntryView entry = views.get(ENTRIES + key) instanceof MusicEntryView view ? view : null;
            if (entry != null && !entry.gone()) {
                if (entry.name() != null && entry.item() != null) {
                    values.put(VariableNames.musicName(key), Formats.text(entry.name()));
                    values.put(VariableNames.musicItem(key), entry.item().key());
                    values.put(VariableNames.musicPlay(key), PlayBody.of(entry.item(), entry.name(), entry.shuffle()));
                }
            } else if (LIST_OK.equals(home.list())) {
                values.put(VariableNames.musicName(key), EMPTY);
                values.put(VariableNames.musicItem(key), EMPTY);
                values.put(VariableNames.musicPlay(key), EMPTY);
            }
        }
        return values;
    }

    private static HueGroupView group(Map<String, View> views, String path) {
        return views.get(path) instanceof HueGroupView group ? group : HueGroupView.UNKNOWN;
    }

    private static boolean usable(Boolean online, boolean gone) {
        return Boolean.TRUE.equals(online) && !gone;
    }

    /** The group's {@code on} as the deck shows it: desired before reported, null when neither is known. */
    private static Boolean effectiveOn(HueGroupView group) {
        return group.desiredOn() != null ? group.desiredOn() : group.reportedOn();
    }

    private static String on(HueGroupView group) {
        return Formats.bool(usable(group.online(), group.gone()) && Boolean.TRUE.equals(effectiveOn(group)));
    }

    private static String brightness(HueGroupView group) {
        Boolean on = effectiveOn(group);
        if (!usable(group.online(), group.gone()) || on == null) {
            return EMPTY;
        }
        if (!on) {
            return Formats.percent(0);
        }
        Double level = group.desiredBrightness() != null ? group.desiredBrightness() : group.reportedBrightness();
        return level == null ? EMPTY : Formats.percent(level);
    }

    /**
     * Whether some usable, lit room or zone shows the scene. The scene follows the <em>family</em>: a
     * {@code desired.lighting} that has no {@code activeScene} means a manual change cleared it, and only a group
     * with no {@code desired.lighting} at all falls back to the reported scene.
     */
    private static boolean sceneActive(Map<String, View> views, String scene) {
        for (Map.Entry<String, View> entry : views.entrySet()) {
            boolean isGroup = entry.getKey().startsWith(ROOMS) || entry.getKey().startsWith(ZONES);
            if (isGroup && entry.getValue() instanceof HueGroupView group && usable(group.online(), group.gone())
                && Boolean.TRUE.equals(effectiveOn(group)) && scene.equals(effectiveScene(group))) {
                return true;
            }
        }
        return false;
    }

    private static String effectiveScene(HueGroupView group) {
        return group.desiredLighting() ? group.desiredActiveScene() : group.reportedActiveScene();
    }

    private static boolean playing(SonosRoomView room) {
        return PLAYING.equals(room.playback()) || TRANSITIONING.equals(room.playback());
    }

    private static boolean grouped(SonosRoomView room) {
        List<String> members = room.desiredMembers() != null ? room.desiredMembers() : room.reportedMembers();
        return members != null && members.size() > 1;
    }

    /** The mute as the deck shows it: desired before reported, so a key flips at once and settles on the report. */
    private static boolean muted(SonosRoomView room) {
        Boolean muted = room.desiredMuted() != null ? room.desiredMuted() : room.reportedMuted();
        return Boolean.TRUE.equals(muted);
    }

    private static String volume(SonosRoomView room) {
        if (Boolean.TRUE.equals(room.fixedVolume())) {
            return EMPTY;
        }
        Integer level = room.desiredVolume() != null ? room.desiredVolume() : room.reportedVolume();
        return level == null ? EMPTY : Formats.percent(level);
    }

    private static String track(SonosRoomView room) {
        boolean hasTitle = present(room.trackTitle());
        if (hasTitle && present(room.trackArtist())) {
            return Formats.text(room.trackArtist() + ARTIST_TITLE_SEPARATOR + room.trackTitle());
        }
        if (hasTitle) {
            return Formats.text(room.trackTitle());
        }
        return Formats.text(room.streamTitle());
    }

    /** The favourite's key as the service sent it: a key is already safe in a variable, anything else is dropped. */
    private static String favourite(SonosRoomView room) {
        return ResourceKey.isValid(room.favourite()) ? room.favourite() : EMPTY;
    }

    /** The item as {@code <provider>:<type>:<id>}; the view holds one only if it passed the patterns. */
    private static String item(SonosRoomView room) {
        return room.item() == null ? EMPTY : room.item().key();
    }

    private static boolean present(String text) {
        return text != null && !text.isBlank();
    }
}
