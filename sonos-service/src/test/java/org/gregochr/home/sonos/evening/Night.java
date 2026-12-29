package org.gregochr.home.sonos.evening;

import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Start;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;

/** An evening being written; a step with no room is room 1's. */
final class Night {
    private final String id;
    private final String title;
    private final List<Start> start = new ArrayList<>();
    private final List<Step> steps = new ArrayList<>();
    private final Map<Integer, Sound> heard = new LinkedHashMap<>();

    Night(String id, String title) {
        this.id = id;
        this.title = title;
    }

    Night room(Address address, State state) {
        return room(start.size() + 1, address, state, start.size() + 1);
    }

    Night room(int room, Address address, State state, int leader) {
        start.add(new Start(room, address, state, leader));
        return this;
    }

    Night sounding() {
        return room(Address.RADIO_RELAY, State.PLAYING);
    }

    Night quiet() {
        return room(Address.ALBUM, State.STOPPED);
    }

    Night at(int second, What what) {
        return at(second, what, "");
    }

    Night at(int second, What what, String arg) {
        steps.add(new Step(second, 1, what, arg, false, Anchor.AT_SECOND));
        return this;
    }

    Night unreported(int second, What what, String arg) {
        steps.add(new Step(second, 1, what, arg, true, Anchor.AT_SECOND));
        return this;
    }

    Night between(int second, What what, String arg) {
        steps.add(new Step(second, 1, what, arg, false, Anchor.BETWEEN_READ_AND_SEND));
        return this;
    }

    Night of(int second, int room, What what, String arg) {
        steps.add(new Step(second, room, what, arg, false, Anchor.AT_SECOND));
        return this;
    }

    void hears(int end, int restores, Sound... sounds) {
        for (int i = 0; i < sounds.length; i++) {
            heard.put(i + 1, sounds[i]);
        }
        Evenings.add(new Evening(id, title, List.copyOf(start), List.copyOf(steps), end, Map.copyOf(heard), restores));
    }
}
