package org.gregochr.home.sonos.room;

import java.util.List;

import com.fasterxml.jackson.annotation.JsonIgnore;
import com.fasterxml.jackson.annotation.JsonInclude;
import org.gregochr.home.platform.core.state.ReportsOnline;
import org.gregochr.home.platform.core.state.Unknown;
import org.gregochr.home.sonos.device.Track;

/**
 * A room's reported state (docs/PLAN.md section 5.1). Nothing here is a URI or a device id: {@code id} is a hash.
 *
 * @param id the room's hashed id
 * @param online the platform's member: true while commands to the room can work, so the speaker answers and does
 *     not refuse the service
 * @param apiDisabled true while the speaker refuses the service (a diagnostic: it is already folded into
 *     {@code online})
 * @param coordinator the key of the room's group coordinator, or null if it has no key
 * @param members every room of the group including this one, sorted by key
 * @param playback {@code PLAYING}, {@code PAUSED}, {@code STOPPED}, {@code TRANSITIONING} or {@code NO_MEDIA}
 * @param volume this room's own volume, as the speaker reports it
 * @param muted true if this room is muted
 * @param fixedVolume true if this room's output is fixed, so volume commands cannot change it
 * @param track the track playing, or null
 * @param source what the coordinator plays from: a kind such as {@code queue} or {@code radio}
 * @param favourite the key of the favourite the coordinator plays, or null
 * @param item the music item the coordinator is loaded with, or null
 * @param streamTitle the title of a stream started through the service, or null
 * @param art the keyed id of the coordinator's art (its track's, else what is loaded), or null when there is none or
 *     it can never be fetched; never the reference itself
 * @param unknown the members the service does not know yet (ADR-0045): they say nothing, whatever they show
 * @param mediaKey what the coordinator has loaded, as {@link MediaUris#key} gives it, or null: never sent to a
 *     client, it lets a ramp tell a change of stream from a change of track (STEP-9 2.4)
 */
public record RoomState(String id, boolean online, boolean apiDisabled, String coordinator, List<String> members,
                        String playback, Integer volume, Boolean muted, Boolean fixedVolume, Track track,
                        String source, String favourite, ItemValue item,
                        String streamTitle, String art,
                        @JsonInclude(JsonInclude.Include.NON_EMPTY) Unknown unknown,
                        @JsonIgnore String mediaKey) implements ReportsOnline {

    /**
     * Copies the members.
     *
     * @throws NullPointerException if the members are null
     */
    public RoomState {
        members = List.copyOf(members);
    }

    /** A state of which everything is known. */
    public RoomState(String id, boolean online, boolean apiDisabled, String coordinator, List<String> members,
            String playback, Integer volume, Boolean muted, Boolean fixedVolume, Track track, String source,
            String favourite, ItemValue item, String streamTitle, String art, String mediaKey) {
        this(id, online, apiDisabled, coordinator, members, playback, volume, muted, fixedVolume, track, source,
            favourite, item, streamTitle, art, Unknown.NONE, mediaKey);
    }

    /**
     * The state of a portable speaker that has gone to sleep: still a room, but offline.
     *
     * @param id the room's hashed id
     * @return the state
     */
    public static RoomState asleep(String id) {
        return new RoomState(id, false, false, null, List.of(), null, null, null, null, null, null, null, null,
            null, null, Unknown.of(RoomState.class, List.of("playback", "volume", "muted", "fixedVolume", "track",
                "source", "favourite", "item", "streamTitle", "art")), null);
    }
}
