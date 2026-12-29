package org.gregochr.home.sonos.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

/** What a load of ours may not do to what a room holds, or to what is coming out of it. */
final class Judge {

    /** The station's own address behind each relay address sent. */
    private final Map<String, String> behind = new HashMap<>();
    private final Household household;
    private final World world;
    /** The service is handing its rooms back: then a playing room is loaded on purpose. */
    boolean shuttingDown;

    Judge(Household household) {
        this.household = household;
        this.world = household.world;
    }

    void relayed(String relayUri, String stationUri) {
        behind.put(relayUri, stationUri);
    }

    /** Before a load of ours of {@code station} at {@code target}. */
    void load(Speaker speaker, String station, String target, boolean play) {
        replacesTheChoice(speaker, station);
        if (play && speaker.leftQuiet()) {
            world.violated("R1: a room first heard stopped after a restart is played, room " + speaker.number);
        }
        boolean usualMove = Household.isRelayAddress(target) && !speaker.onRelay();
        if (speaker.audible() && !usualMove && !shuttingDown) {
            world.violated("R9: recovery loads a room with sound coming out, room " + speaker.number);
        }
    }

    /**
     * Once a person has put something else there, only a press here or the usual move of a station we relay may load
     * the room. One switched after the service read it and before it sent cannot be helped.
     */
    void leftAsSwitched(Speaker speaker, String station, String target) {
        if (!speaker.switchedAway || speaker.uri.equals(speaker.ourUri)) {
            return;
        }
        boolean usualMove = Household.isRelayAddress(target) && speaker.uri.equals(station);
        // Without a sure answer to our load, the station's own address may be the one it replaced.
        if (usualMove || speaker.answerLost && speaker.uri.equals(station)) {
            return;
        }
        if (speaker.switchedAt - speaker.readAt > 0 && world.now() - speaker.readAt < 5_000_000_000L) {
            world.truth.ambiguous("source-switched-between-read-and-send");
        } else {
            world.violated("SWITCH: a load of ours replaces what was chosen in the app since, room " + speaker.number);
        }
    }

    /** A command's own address reached the speaker: if it is what was last chosen, that is now what is due. */
    void received(Speaker speaker, String uri) {
        String held = behind.getOrDefault(uri, uri);
        household.groups.of(speaker.number).forEach(member -> {
            Room room = world.truth.room(member);
            room.chosenSent |= room.chosen != null && contentOf(room.chosen).equals(held);
        });
    }

    /** A load of ours gives a room what it holds, or what was last chosen for it; never an earlier station. */
    private void replacesTheChoice(Speaker speaker, String station) {
        List<Integer> group = household.groups.of(speaker.number);
        String chosen = world.truth.room(group.get(0)).chosen;
        String held = behind.getOrDefault(speaker.uri, speaker.uri);
        if (chosen == null || !world.truth.room(group.get(0)).chosenSent) {
            return;
        }
        if (held.isEmpty() || held.startsWith("x-rincon:") || held.equals(station)) {
            return;
        }
        if (!contentOf(chosen).equals(station)) {
            world.violated("R8: a load of ours puts an earlier station over what was chosen since, room "
                + speaker.number);
        }
    }

    private static String contentOf(String chosen) {
        return switch (chosen) {
            case "radio_one" -> Household.FAVOURITE_URI;
            case "radio_two" -> Household.OTHER_URI;
            case "apple-track" -> Household.ITEM_URI;
            default -> chosen;
        };
    }
}
