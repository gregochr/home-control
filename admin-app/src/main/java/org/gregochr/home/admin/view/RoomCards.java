package org.gregochr.home.admin.view;

import java.util.List;
import java.util.Set;
import java.util.stream.Collectors;

import org.gregochr.home.admin.read.Catalogue;
import org.gregochr.home.admin.read.SonosRoom;

/** Builds the Sonos room cards: every display rule of a room lives here, in Java, where the gates measure it. */
final class RoomCards {

    private static final String KIND = "rooms";
    private static final Set<String> PLAYING = Set.of("PLAYING", "TRANSITIONING");
    private static final String ARROW = " → ";

    private RoomCards() {
    }

    /**
     * Says whether a room counts as playing.
     *
     * @param room the room
     * @return true when it is not gone and plays or is about to
     */
    static boolean playing(SonosRoom room) {
        return !room.gone() && room.playback() != null && PLAYING.contains(room.playback());
    }

    static RoomCard card(SonosRoom room, Catalogue names) {
        String name = names.nameOf(KIND, room.key());
        Pill pill = pill(room);
        boolean playing = playing(room);
        String track = track(room);
        String source = text(room.source());
        // With no favourite the key is empty, and an empty key is its own name.
        String favourite = names.nameOf("favourites", text(room.favourite()));
        boolean hasFavourite = !text(room.favourite()).isEmpty();
        String group = group(room, names);
        String activity = Activity.of(room.pendingCommandId(), room.desiredPresent());
        return new RoomCard(name, Letters.of(name), "/v1/rooms/" + room.key(), pill.text(), pill.tone().css(),
            playing, !track.isEmpty(), track, !source.isEmpty(), source, hasFavourite,
            favourite, room.volume() != null, Percent.meter(volume(room)), volumeText(room),
            !group.isEmpty(), group, !activity.isEmpty(), activity, room.art() != null,
            room.art() == null ? "" : Links.roomArt(room.key(), room.art()));
    }

    private record Pill(String text, Tone tone) {
    }

    private static Pill pill(SonosRoom room) {
        Pill pill;
        if (room.gone()) {
            pill = new Pill("Gone", Tone.BAD);
        } else if (Boolean.TRUE.equals(room.apiDisabled())) {
            pill = new Pill("API disabled", Tone.WARN);
        } else if (Boolean.FALSE.equals(room.online())) {
            boolean asleep = Boolean.FALSE.equals(room.apiDisabled()) && room.members() != null
                && room.members().isEmpty();
            pill = asleep ? new Pill("Asleep", Tone.OFF) : new Pill("Offline", Tone.BAD);
        } else if (Boolean.TRUE.equals(room.online())) {
            pill = new Pill("Online", Tone.GOOD);
        } else {
            pill = new Pill("Unknown", Tone.WARN);
        }
        return pill;
    }

    private static String track(SonosRoom room) {
        String artist = text(room.artist());
        String title = text(room.title());
        String line;
        if (!title.isEmpty()) {
            line = artist.isEmpty() ? title : artist + " – " + title;
        } else {
            line = text(room.streamTitle());
        }
        return line;
    }

    private static double volume(SonosRoom room) {
        return room.volume() == null ? 0 : room.volume();
    }

    private static String volumeText(SonosRoom room) {
        if (room.volume() == null) {
            return "";
        }
        StringBuilder text = new StringBuilder(Percent.text(room.volume()));
        if (room.desiredVolume() != null && !room.desiredVolume().equals(room.volume())) {
            text.append(ARROW).append(Percent.text(room.desiredVolume()));
        }
        if (Boolean.TRUE.equals(room.fixedVolume())) {
            text.append(", fixed");
        }
        if (Boolean.TRUE.equals(room.muted())) {
            text.append(", muted");
        }
        return text.toString();
    }

    private static String group(SonosRoom room, Catalogue names) {
        List<String> members = room.members();
        if (members == null || members.isEmpty()) {
            return "";
        }
        String coordinator = text(room.coordinator());
        if (coordinator.equals(room.key()) && members.size() > 1) {
            return "leads " + members.stream().filter(member -> !member.equals(room.key()))
                .map(member -> names.nameOf(KIND, member)).collect(Collectors.joining(", "));
        }
        if (!coordinator.isEmpty() && !coordinator.equals(room.key())) {
            return "in " + names.nameOf(KIND, coordinator) + "'s group";
        }
        // With no known coordinator and several members the room is not alone, but nothing says who leads.
        return members.size() > 1 ? "" : "on its own";
    }

    private static String text(String value) {
        return value == null ? "" : value;
    }
}
