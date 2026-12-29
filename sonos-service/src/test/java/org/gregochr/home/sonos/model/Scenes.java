package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.evening.Evening.What;

/** Version 3, section 13's targeted runs: a random evening with what the main run draws thinly drawn into it. */
final class Scenes {

    private Scenes() {
    }

    /**
     * Over 10 minutes of quiet, then out of reach, then back: a room heard at first is gone for longer than anything is
     * owed, comes back saying PLAYING with nobody connected, and goes out of reach again saying so. Nothing is owed to
     * it then: LAST ALIVE. A play pressed in between, that never reaches, lets a debt be made at all.
     */
    static void quietSpell(RandomEvenings script) {
        script.later(5, script.quietRoom, What.AWAY, "");
        script.later(RandomEvenings.QUIET, script.quietRoom, What.BACK, "PLAYING STALE");
        // Pressed and never run: the room is no longer resigned, and no more alive than before.
        script.later(RandomEvenings.QUIET + 10, script.quietRoom, What.DECK_PLAY, "NEVER_REACHES");
        script.later(RandomEvenings.QUIET + 20, script.quietRoom, What.AWAY, "");
        script.later(RandomEvenings.QUIET + 50, script.quietRoom, What.BACK, "STOPPED");
    }

    /**
     * Version 3, section 13's targeted run: the evening as above, and in it a call that times out, a newer load of the
     * same address answered, and then the old call landing.
     */
    static RandomEvenings withOldCall(long seed) {
        RandomEvenings script = new RandomEvenings(seed);
        oldCall(script);
        return script;
    }

    /** Section 13's second targeted run: a station that opens and stops by itself, in nearly every story. */
    static RandomEvenings withStationStopping(long seed) {
        RandomEvenings script = new RandomEvenings(seed);
        script.stopsOften = true;
        int room = 1 + script.draw("stopping").nextInt(script.rooms);
        script.later(1 + script.draw("stopping").nextInt(script.horizon / 2), room, What.PLAY_FAVOURITE,
            "RADIO_DIRECTLY ANSWERED");
        return script;
    }

    private static void oldCall(RandomEvenings script) {
        int room = 1 + script.draw("old call").nextInt(script.rooms);
        int which = script.draw("old call").nextInt(100);
        String address = which < 60 ? "RADIO" : which < 85 ? "RADIO_DIRECTLY" : "SECOND";
        int first = 1 + script.draw("old call").nextInt(script.horizon / 2);
        int newer = first + 2 + script.draw("old call").nextInt(20);
        script.later(first, room, What.PLAY_FAVOURITE, address + " TIMES_OUT");
        script.later(newer, room, What.PLAY_FAVOURITE, address + " ANSWERED");
        if (!address.equals("RADIO_DIRECTLY")) {
            script.relayed(newer, room);
        }
        script.later(newer + script.landsAfter(), room, What.SEND_LANDS, "");
    }
}
