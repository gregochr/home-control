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

    /** A load of ours gives a room what it holds, or what was last chosen for it; never an earlier station. */
    private void replacesTheChoice(Speaker speaker, String station) {
        List<Integer> group = household.groups.of(speaker.number);
        String chosen = world.truth.room(group.get(0)).chosen;
        String held = behind.getOrDefault(speaker.uri, speaker.uri);
        if (chosen == null || held.isEmpty() || held.startsWith("x-rincon:") || held.equals(station)) {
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
