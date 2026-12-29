package org.gregochr.home.sonos.model;

import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;
import org.gregochr.home.sonos.device.TransportState;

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
    /**
     * In 1 evening of 20 a dead station is one whose loads are taken and stand stopped (its own address as dead as our
     * relay of it), so that a restore goes onto it: after a press, and with none behind it.
     */
    static void deadStations(RandomEvenings script) {
        if (script.draw("dead stands").nextInt(100) < 5) {
            script.later(1, 1, What.DEAD_STANDS, "");
        }
    }

    /**
     * A speaker goes away; for 1 leader in 5 as a favourite's call is out, which either gets no answer or is refused at
     * once as offline (never sent).
     */
    static Step goesAway(RandomEvenings script, int second, int room, boolean leads, String lingers) {
        int dies = leads ? script.draw("dies with a call out").nextInt(100) : 100;
        if (dies >= 20) {
            return RandomEvenings.step(second, room, What.AWAY, lingers, false);
        }
        script.later(second + 1, room, What.AWAY, lingers);
        // Only one send at a time waits to hear that it never arrived.
        boolean refused = dies < 10 && !script.sent;
        if (refused) {
            script.sent = true;
            script.later(second + 2, room, What.SEND_NEVER_ARRIVED, "");
        }
        String how = refused ? "RADIO SENT" : "RADIO TIMES_OUT";
        return RandomEvenings.step(second, room, What.PLAY_FAVOURITE, how, false);
    }

    /**
     * What a speaker says as it comes back: 1 in 5 has forgotten what it held, as one that died does; else what a
     * person made of it, else one of what it might.
     */
    static String backAs(RandomEvenings script, Speaker speaker) {
        if (script.draw("comes back empty").nextInt(100) < 20) {
            return "STOPPED EMPTY";
        }
        if (speaker.state == TransportState.STOPPED || speaker.state == TransportState.PAUSED) {
            return speaker.state.name();
        }
        int roll = script.draw("back").nextInt(100);
        return roll < 50 ? "STOPPED" : roll < 85 ? "PLAYING" : "TRANSITIONING";
    }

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
