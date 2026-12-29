package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.TransportState;

/** What a load of ours may not do to what a room holds, or to what is coming out of it. */
final class Judge {

    /** Row 8: "the group changed under 10 s ago" the service waits; until then it may not have seen it. */
    private static final long GROUPING = Duration.ofSeconds(10).toNanos();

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
        mayBeRestored(speaker, play && !usualMove && !shuttingDown);
        if (speaker.audible() && !usualMove && !shuttingDown) {
            world.violated("R9: recovery loads a room with sound coming out, room " + speaker.number);
        }
    }

    /**
     * Version 3, section 8: RESTORE never "on PLAYING anywhere but OWED_RELAY" (judged of a {@code restore}) nor "for a
     * room that doesn't lead".
     */
    private void mayBeRestored(Speaker speaker, boolean restore) {
        if (restore && speaker.state == TransportState.PLAYING && !speaker.onRelay()) {
            world.violated("V3: restores over a speaker that says PLAYING off the relay, room " + speaker.number);
        }
        if (household.groups.head(speaker.number) != speaker && !household.groups.changedWithin(GROUPING)) {
            world.violated("V3: a room that does not lead is loaded, room " + speaker.number);
        }
    }

    /**
     * A load without Play. Version 3, section 7: asked again under the lock, "the room still HOLDS the relay address
     * being replaced" and it is "not read PLAYING or TRANSITIONING unless silence is last".
     */
    void quietSwap(Speaker speaker) {
        // A start in the app that the service cannot tell from a pause that did not take is in 3.5's list: the pause
        // stands, and silence is last as far as the service knows.
        boolean unheard = world.truth.appStartUnheard(household.groups.of(speaker.number));
        if (speaker.audible() && !unheard && !world.truth.room(speaker.number).silenced) {
            world.violated("V7: a quiet swap of a room that sounds, room " + speaker.number);
        }
        if (!speaker.onRelay()) {
            world.violated("V7: a quiet swap over an address that is not the relay's, room " + speaker.number);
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
