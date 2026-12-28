package org.gregochr.home.deck.deck;

import java.util.ArrayList;
import java.util.List;
import java.util.regex.Pattern;

import org.gregochr.home.deck.events.ServiceName;

/**
 * Every Companion custom variable the adapter writes, by name (STEP-5 5b, "Variable names"). A name is
 * {@code [a-z0-9_]} only, so it goes into the request path unencoded; {@link #checked} fails on one that is not,
 * which would be a bug here rather than a configuration problem, because every key in a name is a
 * {@code ResourceKey}. Each suffix set is fixed for its kind and no suffix ends with {@code _<another suffix>}, so
 * two different keys never produce the same name.
 */
public final class VariableNames {

    /** The pushed unix time of the adapter's own last tick. */
    public static final String DECK_SYNC_TS = "deck_sync_ts";

    /** The short text of the deck's latest failed command, or empty. */
    public static final String DECK_LAST_ERROR = "deck_last_error";

    private static final Pattern VALID = Pattern.compile("[a-z0-9_]{1,64}");

    private VariableNames() {
    }

    /**
     * Names the {@code 1}/{@code 0} variable for a service's home resource being online.
     *
     * @param service the service
     * @return {@code hue_online}, {@code sonos_online} or {@code music_online}
     */
    public static String online(ServiceName service) {
        return checked(service.wire() + "_online");
    }

    /**
     * Names the variable that shows the adapter's own stream to a service.
     *
     * @param service the service
     * @return {@code hue_link}, {@code sonos_link} or {@code music_link}
     */
    public static String link(ServiceName service) {
        return checked(service.wire() + "_link");
    }

    /**
     * Names the variable that holds when a service's stream was last fresh.
     *
     * @param service the service
     * @return {@code hue_sync_ts}, {@code sonos_sync_ts} or {@code music_sync_ts}
     */
    public static String syncTs(ServiceName service) {
        return checked(service.wire() + "_sync_ts");
    }

    /**
     * Names a Hue room's on variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String hueRoomOn(String key) {
        return checked("hue_room_" + key + "_on");
    }

    /**
     * Names a Hue room's brightness variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String hueRoomBrightness(String key) {
        return checked("hue_room_" + key + "_brightness");
    }

    /**
     * Names a Hue zone's on variable.
     *
     * @param key the zone key
     * @return the name
     */
    public static String hueZoneOn(String key) {
        return checked("hue_zone_" + key + "_on");
    }

    /**
     * Names a Hue zone's brightness variable.
     *
     * @param key the zone key
     * @return the name
     */
    public static String hueZoneBrightness(String key) {
        return checked("hue_zone_" + key + "_brightness");
    }

    /**
     * Names a Hue scene's active variable.
     *
     * @param key the scene key
     * @return the name
     */
    public static String hueSceneActive(String key) {
        return checked("hue_scene_" + key + "_active");
    }

    /**
     * Names a Sonos room's online variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomOnline(String key) {
        return checked("sonos_room_" + key + "_online");
    }

    /**
     * Names a Sonos room's playing variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomPlaying(String key) {
        return checked("sonos_room_" + key + "_playing");
    }

    /**
     * Names a Sonos room's grouped variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomGrouped(String key) {
        return checked("sonos_room_" + key + "_grouped");
    }

    /**
     * Names a Sonos room's muted variable: {@code 1} while the room's own speaker is muted or about to be.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomMuted(String key) {
        return checked("sonos_room_" + key + "_muted");
    }

    /**
     * Names a Sonos room's volume variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomVolume(String key) {
        return checked("sonos_room_" + key + "_volume");
    }

    /**
     * Names a Sonos room's track variable.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomTrack(String key) {
        return checked("sonos_room_" + key + "_track");
    }

    /**
     * Names a Sonos room's favourite variable: the key of the favourite it is loaded with, or empty.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomFavourite(String key) {
        return checked("sonos_room_" + key + "_favourite");
    }

    /**
     * Names a Sonos room's item variable: {@code <provider>:<type>:<id>} of the music item it is loaded with, or
     * empty.
     *
     * @param key the room key
     * @return the name
     */
    public static String sonosRoomItem(String key) {
        return checked("sonos_room_" + key + "_item");
    }

    /**
     * Names a music entry's label variable.
     *
     * @param key the entry's key
     * @return the name
     */
    public static String musicName(String key) {
        return checked("music_" + key + "_name");
    }

    /**
     * Names a music entry's item variable: {@code <provider>:<type>:<id>}, as {@link #sonosRoomItem} writes it.
     *
     * @param key the entry's key
     * @return the name
     */
    public static String musicItem(String key) {
        return checked("music_" + key + "_item");
    }

    /**
     * Names a music entry's play variable: the part of a play request's body that a button takes.
     *
     * @param key the entry's key
     * @return the name
     */
    public static String musicPlay(String key) {
        return checked("music_" + key + "_play");
    }

    /**
     * Lists every variable a layout produces, in a stable order: the adapter's own, then each service's, Hue's
     * groups and scenes, then Sonos's rooms, then the music entries.
     *
     * @param layout the checked layout
     * @return the names, one per variable and none twice; as many as {@link DeckLayout#variableCount()}
     */
    public static List<String> all(DeckLayout layout) {
        List<String> names = new ArrayList<>(layout.variableCount());
        names.add(DECK_SYNC_TS);
        names.add(DECK_LAST_ERROR);
        for (ServiceName service : layout.services()) {
            names.add(online(service));
            names.add(link(service));
            names.add(syncTs(service));
        }
        for (String key : layout.hueRooms()) {
            names.add(hueRoomOn(key));
            names.add(hueRoomBrightness(key));
        }
        for (String key : layout.hueZones()) {
            names.add(hueZoneOn(key));
            names.add(hueZoneBrightness(key));
        }
        for (String key : layout.hueScenes()) {
            names.add(hueSceneActive(key));
        }
        for (String key : layout.sonosRooms()) {
            names.add(sonosRoomOnline(key));
            names.add(sonosRoomPlaying(key));
            names.add(sonosRoomGrouped(key));
            names.add(sonosRoomMuted(key));
            names.add(sonosRoomVolume(key));
            names.add(sonosRoomTrack(key));
            names.add(sonosRoomFavourite(key));
            names.add(sonosRoomItem(key));
        }
        for (String key : layout.musicEntries()) {
            names.add(musicName(key));
            names.add(musicItem(key));
            names.add(musicPlay(key));
        }
        return List.copyOf(names);
    }

    /**
     * Asserts that a name is made only of {@code [a-z0-9_]}.
     *
     * @param name the name
     * @return the name
     * @throws IllegalStateException if it is not: a bug, since every key in a name was already validated
     */
    static String checked(String name) {
        if (!VALID.matcher(name).matches()) {
            throw new IllegalStateException("A variable name must be lowercase letters, digits and underscores: "
                + name.length() + " characters");
        }
        return name;
    }
}
