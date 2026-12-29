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
            truth.pressRan(group, stage.world.now());
        }
        playHeld(speaker, group);
    }

    private void favourite(Speaker speaker, List<Integer> group, String arg) {
        String[] words = arg.split(" ");
        boolean relayed = !words[0].equals("RADIO_DIRECTLY");
        boolean second = words[0].equals("SECOND");
        stage.extra(speaker.number).direct = second ? Stage.SECOND_DIRECT_URI : Household.FAVOURITE_URI;
        String uri = second ? Stage.SECOND_RELAY_URI : relayed ? Stage.RELAY_URI : Household.FAVOURITE_URI;
        truth.pressedMusic(group, stage.world.now(), true);
        truth.pressRan(group, stage.world.now());
        // Section 5, wasThere: the address the load was to replace, that load unsure.
        speaker.replacedByUs = words[1].equals("TIMES_OUT") && !speaker.uri.equals(uri);
        speaker.replaced = speaker.uri;
        switch (words[1]) {
            case "ANSWERED" -> stage.take(speaker, uri, TransportState.TRANSITIONING);
            case "TIMES_OUT_STOPPED" -> stage.take(speaker, uri, TransportState.STOPPED);
            default -> stage.extra(speaker.number).inFlight = uri;
        }
        truth.armedByPress(group, stage.world.now(), true);
        int direct = words[1].equals("ANSWERED") ? DUE_STILL_OPENING : DUE;
        service.lookAfresh(speaker.number, relayed ? DUE_ALONE : direct);
    }

    private void move(Speaker speaker, List<Integer> group, String arg) {
        if (arg.equals("ANSWERED")) {
            stage.take(speaker, Stage.RELAY_URI, TransportState.TRANSITIONING);
            truth.moved(group);
            truth.ourFailure(group, stage.world.now(), true);
        } else {
            stage.extra(speaker.number).inFlight = Stage.RELAY_URI;
        }
        service.lookAfresh(speaker.number, DUE_ALONE);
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

    /** Section 2: "A send that certainly never arrived is taken out of the memory as if never sent". */
    private void neverArrived(Speaker speaker) {
        stage.extra(speaker.number).inFlight = null;
        stage.extra(speaker.number).direct = Stage.second(speaker.uri) ? Stage.SECOND_DIRECT_URI
            : Household.FAVOURITE_URI;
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
        // Section 2: "A plain play of a room that has SOUND is HEARD at the press."
        if (speaker.reachable && Stage.ours(speaker.uri) && !speaker.holdsReplaced()
            && stage.sound(speaker.number) != Sound.SILENT) {
            group.forEach(truth::playing);
        }
        if (!arg.equals("NEVER_REACHES")) {
            truth.pressRan(group, stage.world.now());
        }
        if (arg.equals("REACHES")) {
            playHeld(speaker, group);
        } else if (arg.equals("TIMES_OUT") && pressedCounts(speaker)) {
            truth.armedByPress(group, stage.world.now(), false);
            service.lookAfresh(speaker.number, speaker.onRelay() ? DUE_ALONE : DUE);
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
