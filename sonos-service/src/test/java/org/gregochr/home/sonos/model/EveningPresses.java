package org.gregochr.home.sonos.model;

import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;

/** An evening's presses on the deck, and the usual move: what each does to the speaker and what the truth is told. */
final class EveningPresses {

    /** A load with nobody connected, and one with someone or a direct one, is first looked at after these. */
    private static final int DUE_ALONE = 5;
    private static final int DUE = 10;
    /** A direct load, answered and still TRANSITIONING. */
    private static final int DUE_STILL_OPENING = 30;

    private final Stage stage;
    private final IdealService service;
    private final Truth truth;
    private final Map<Integer, Long> pressedAt = new HashMap<>();
    /** The favourite whose call is out, by the speaker it went to, and who led then. */
    private final Map<Integer, Sent> out = new HashMap<>();

    private record Sent(String arg, List<Integer> group) {
    }

    EveningPresses(Stage stage, IdealService service) {
        this.stage = stage;
        this.service = service;
        this.truth = stage.world.truth;
    }

    /** A press on the deck, or the usual move. */
    void press(Step step) {
        int room = step.room();
        Speaker speaker = stage.speaker(room);
        List<Integer> group = stage.household.groups.of(room);
        switch (step.what()) {
            case PLAY_FAVOURITE -> favourite(speaker, group, step.arg());
            case MOVE -> move(speaker, group, step.arg());
            case DECK_PAUSE -> {
                truth.pressedSilence(group, stage.world.now(), "DECK_PAUSE");
                pauseReaches(speaker, group, step);
            }
            case DECK_PLAY -> deckPlay(speaker, group, step.arg());
            case DECK_ALBUM_NEVER_REACHES -> {
                // Version 3, section 1: the last press "like any other"; it reached nothing, so nothing is replaced.
                service.asked(speaker.number);
                truth.pressedMusic(group, stage.world.now(), false);
            }
            case SEND_NEVER_ARRIVED -> neverArrived(speaker);
            case SEND_ANSWERED -> answered(speaker);
            case PAUSE_QUEUED -> {
                service.queued(room, true);
                truth.pressedSilence(group, stage.world.now(), "DECK_PAUSE");
            }
            case QUEUED_PAUSE_RUNS -> {
                service.queued(room, false);
                if (truth.room(room).silenced) {
                    truth.pressRan(group, stage.world.now());
                    pauseReaches(speaker, group, step);
                } else {
                    olderPauseRuns(speaker, step);
                }
            }
            case TOGGLE_QUEUED -> {
                service.queued(room, true);
                pressedAt.put(room, stage.world.now());
                truth.pressedSilence(group, stage.world.now(), "DECK_TOGGLE");
            }
            default -> {
                service.queued(room, false);
                queuedPlayRuns(speaker, group);
            }
        }
    }

    /** The toggle that waited runs as Play: it counts from now, unless a newer pause was pressed meanwhile. */
    private void queuedPlayRuns(Speaker speaker, List<Integer> group) {
        service.asked(speaker.number);
        if (!truth.silencePressedAfter(group, pressedAt.get(speaker.number))) {
            truth.pressedMusic(group, stage.world.now(), true);
            plainPlayRan(speaker, group);
            heardAtThePress(speaker, group);
        }
        playHeld(speaker, group);
    }

    private void favourite(Speaker speaker, List<Integer> group, String arg) {
        String[] words = arg.split(" ");
        boolean relayed = !words[0].equals("RADIO_DIRECTLY");
        boolean second = words[0].equals("SECOND");
        String uri = second ? Stage.SECOND_RELAY_URI : relayed ? Stage.RELAY_URI : Household.FAVOURITE_URI;
        if (words[1].equals("SENT")) {
            // Section 2: a send that never arrived is "as if never sent". Until its end is known the command is
            // running (row 3); the press stands, and no new age comes of it.
            truth.pressedMusic(group, stage.world.now(), false);
            stage.extra(speaker.number).inFlight = uri;
            stage.extra(speaker.number).usedUp = false;
            service.queued(speaker.number, true);
            out.put(speaker.number, new Sent(words[0] + " ANSWERED", group));
            return;
        }
        stage.extra(speaker.number).direct = second ? Stage.SECOND_DIRECT_URI : Household.FAVOURITE_URI;
        truth.pressedMusic(group, stage.world.now(), true);
        truth.pressRan(group, stage.world.now());
        ends(speaker, uri, words[1]);
        truth.armedByPress(group, stage.world.now(), true);
        int direct = words[1].equals("ANSWERED") ? DUE_STILL_OPENING : DUE;
        service.lookAfresh(speaker.number, relayed ? DUE_ALONE : direct);
    }

    /** What the favourite's call did to the speaker, by the way it ended. */
    private void ends(Speaker speaker, String uri, String how) {
        // Section 5, wasThere: the address the load was to replace, that load unsure.
        speaker.replacedByUs = how.equals("TIMES_OUT") && !speaker.uri.equals(uri);
        speaker.replaced = speaker.uri;
        switch (how) {
            case "ANSWERED" -> stage.take(speaker, uri, TransportState.TRANSITIONING);
            case "TIMES_OUT_STOPPED" -> stage.take(speaker, uri, TransportState.STOPPED);
            default -> {
                stage.extra(speaker.number).inFlight = uri;
                stage.extra(speaker.number).usedUp = false;
            }
        }
        if (how.equals("ANSWERED")) {
            stage.answered(speaker.number, uri);
        }
    }

    private void move(Speaker speaker, List<Integer> group, String arg) {
        if (arg.equals("ANSWERED")) {
            stage.take(speaker, Stage.RELAY_URI, TransportState.TRANSITIONING);
            stage.answered(speaker.number, Stage.RELAY_URI);
            truth.moved(group, stage.world.now());
            truth.ourFailure(group, stage.world.now(), true);
        } else {
            stage.extra(speaker.number).inFlight = Stage.RELAY_URI;
            stage.extra(speaker.number).usedUp = false;
        }
        service.lookAfresh(speaker.number, DUE_ALONE);
    }

    void lands(Speaker speaker) {
        String uri = stage.extra(speaker.number).inFlight;
        if (stage.extra(speaker.number).usedUp) {
            landsLate(speaker, uri);
            return;
        }
        stage.take(speaker, uri, TransportState.STOPPED);
        truth.alive(stage.household.groups.of(speaker.number), stage.world.now());
        truth.ourFailure(stage.household.groups.of(speaker.number), stage.world.now(), true);
        service.landed(speaker.number, uri.equals(Stage.RELAY_URI) ? EveningPlayer.DUE_ALONE : EveningPlayer.DUE);
    }

    /**
     * Version 3, section 13: an old call for an address answered since "reads as someone's: quiet, until play is
     * pressed". The speaker is left stopped; a room that stood stopped tells nothing new.
     */
    private void landsLate(Speaker speaker, String uri) {
        if (speaker.moving() && speaker.reachable) {
            truth.appStopped(stage.household.groups.of(speaker.number), stage.world.now());
        }
        stage.take(speaker, uri, TransportState.STOPPED);
        stage.household.shown(speaker.number, speaker.state, speaker.sounding);
        service.look(speaker.number, EveningPlayer.DUE);
    }

    /**
     * A pause runs after play was pressed: version 3, section 1, the LAST PRESS is "the latest by the time it was
     * PRESSED", and a stop our own command explains is not a person's. The speaker stands; nothing else changes.
     */
    private void olderPauseRuns(Speaker speaker, Step step) {
        if (step.arg().startsWith("REACHES") && speaker.moving()) {
            stage.stop(speaker, step.arg().equals("REACHES") ? TransportState.PAUSED : TransportState.STOPPED);
            if (!step.reportLost()) {
                stage.household.shown(speaker.number, speaker.state, speaker.sounding);
            }
        }
    }

    /**
     * The call that was out is answered. It went to the speaker (section 11): if that one has since left the group, the
     * music it was for went on without it.
     */
    private void answered(Speaker speaker) {
        Sent sent = out.remove(speaker.number);
        stage.extra(speaker.number).inFlight = null;
        service.queued(speaker.number, false);
        if (sent.group().equals(stage.household.groups.of(speaker.number))) {
            favourite(speaker, sent.group(), sent.arg());
        }
    }

    /** Section 2: "A send that certainly never arrived is taken out of the memory as if never sent". */
    private void neverArrived(Speaker speaker) {
        stage.extra(speaker.number).inFlight = null;
        service.queued(speaker.number, false);
    }

    /** A pause that reaches leaves the speaker paused, or saying stopped, as a radio pause may. */
    private void pauseReaches(Speaker speaker, List<Integer> group, Step step) {
        if (!step.arg().startsWith("REACHES")) {
            return;
        }
        truth.pauseSent(group);
        truth.silenceReached(group);
        if (speaker.moving()) {
            stage.stop(speaker, step.arg().equals("REACHES") ? TransportState.PAUSED : TransportState.STOPPED);
            if (!step.reportLost()) {
                stage.household.shown(speaker.number, speaker.state, speaker.sounding);
                truth.stopReported(speaker.number);
            }
        }
    }

    private void deckPlay(Speaker speaker, List<Integer> group, String arg) {
        service.asked(speaker.number);
        truth.pressedMusic(group, stage.world.now(), true);
        heardAtThePress(speaker, group);
        if (!arg.equals("NEVER_REACHES")) {
            plainPlayRan(speaker, group);
        }
        if (arg.equals("REACHES")) {
            playHeld(speaker, group);
        } else if (arg.equals("TIMES_OUT") && pressedCounts(speaker)) {
            truth.armedByPress(group, stage.world.now(), false);
            service.lookAfresh(speaker.number, speaker.onRelay() ? DUE_ALONE : DUE);
        }
    }

    /**
     * A plain play that ran. Section 2 makes it PRESSED only "on a room holding our relay's address, or the station's
     * own while a debt for it is open": on any other, and on one out of reach, the debt's cause stays what it was.
     */
    private void plainPlayRan(Speaker speaker, List<Integer> group) {
        boolean pressed = speaker.reachable && pressedCounts(speaker);
        List<Room.Cause> causes = group.stream().map(number -> truth.room(number).cause).toList();
        List<Integer> since = group.stream().map(number -> truth.room(number).pressesSinceFrom).toList();
        truth.pressRan(group, stage.world.now());
        // Neither cause nor from changes, so it is still music pressed since from.
        for (int i = 0; i < group.size() && !pressed; i++) {
            truth.room(group.get(i)).cause = causes.get(i);
            truth.room(group.get(i)).pressesSinceFrom = since.get(i);
        }
    }

    /** Section 2: "A plain play of a room that has SOUND is HEARD at the press." */
    private void heardAtThePress(Speaker speaker, List<Integer> group) {
        if (speaker.reachable && Stage.ours(speaker.uri) && !speaker.holdsReplaced()
                && speaker.state == TransportState.PLAYING && stage.sound(speaker.number) != Sound.SILENT) {
            group.forEach(truth::playing);
        }
    }

    /** Section 2, PRESSED: our relay's address, "or the station's own while a debt for it is open". */
    private boolean pressedCounts(Speaker speaker) {
        return speaker.onRelay()
            || Stage.direct(speaker.uri) && truth.holdsDebt(speaker.number);
    }

    /** Play of what the speaker holds: nothing if it is heard already. */
    private void playHeld(Speaker speaker, List<Integer> group) {
        if (speaker.uri.isEmpty() || stage.sound(speaker.number) != Sound.SILENT) {
            return;
        }
        if (speaker.onRelay()) {
            stage.take(speaker, speaker.uri, TransportState.TRANSITIONING);
            truth.armedByPress(group, stage.world.now(), false);
            service.lookAfresh(speaker.number, DUE_ALONE);
            if (!stage.relayUnreachable && opensNow()) {
                stage.opening(speaker);
            }
        } else if (Stage.direct(speaker.uri)) {
            if (truth.holdsDebt(speaker.number)) {
                // New age: "a press that ran".
                truth.armedByPress(group, stage.world.now(), false);
                service.lookAfresh(speaker.number, DUE);
            }
            speaker.state = TransportState.TRANSITIONING;
            // The press replaces whatever was still opening: one that cannot open does not open later by itself.
            stage.extra(speaker.number).opensAt = -1;
            if (opensNow()) {
                stage.opening(speaker);
            }
        } else {
            stage.heard(speaker);
        }
    }

    /** A press that the station cannot open at once does not open later by itself. */
    private boolean opensNow() {
        return stage.stationAlive && stage.slow == 0;
    }
}
