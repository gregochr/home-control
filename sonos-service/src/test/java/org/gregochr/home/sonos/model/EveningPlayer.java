package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.relay.EndReason;

/**
 * Plays one {@link Evening} against the model's rules alone: the steps go to {@link Stage} and {@link Truth}.
 *
 * <p>What here is the world or STEP-11 3.5, not version 3:
 * <ul>
 * <li>a speaker opens an address in 3 s; a restore against a slow station opens when the station does, a press on the
 * deck that cannot open never does;</li>
 * <li>a station is judged failed after 10 s (3.5);</li>
 * <li>a refused load is refused for the rest of the evening, and a timed-out one changes nothing on the speaker;</li>
 * <li>each room that starts playing one of ours was pressed an hour before.</li>
 * </ul>
 */
final class EveningPlayer {

    /** Seconds without good audio before a station is judged failed. */
    private static final int STATION_JUDGED = 10;
    /** Seconds with nobody connected before a closed listener is a loss. */
    private static final int LOSS_JUDGED = 30;
    /** A load with nobody connected, and one with someone or a direct one, is first looked at after these. */
    private static final int DUE_ALONE = 5;
    private static final int DUE = 10;
    /** A direct load, answered and still TRANSITIONING. */
    private static final int DUE_STILL_OPENING = 30;

    /** What was heard at the end, and what the player could not do as written. */
    record Outcome(Map<Integer, Sound> heard, int restores, List<String> notes, List<String> ambiguous) {
    }

    private final Stage stage;
    private final IdealService service;
    private final Truth truth;
    private final List<Step> anchored = new ArrayList<>();
    private final Map<Integer, Long> pressedAt = new HashMap<>();
    private int stationDiedAt = -1;
    private final Map<Integer, Integer> lostAt = new HashMap<>();
    private boolean shutting;

    private EveningPlayer(Evening evening, boolean givesWhenEither) {
        this.stage = new Stage(evening);
        this.truth = stage.world.truth;
        this.service = new IdealService(stage, givesWhenEither);
        service.afterRead = this::betweenReadAndSend;
    }

    /** Plays the evening; {@code givesWhenEither} is the answer taken where a named ambiguity leaves both open. */
    static Outcome play(Evening evening, boolean givesWhenEither) {
        return new EveningPlayer(evening, givesWhenEither).run(evening);
    }

    private Outcome run(Evening evening) {
        for (int second = 0; second <= evening.endSecond(); second++) {
            stage.second = second;
            stage.openDue();
            for (Step step : evening.steps()) {
                if (step.second() == second && step.anchor() == Anchor.BETWEEN_READ_AND_SEND) {
                    anchored.add(step);
                } else if (step.second() == second) {
                    apply(step);
                }
            }
            judge();
            service.tick();
            if (shutting) {
                shutDown();
            }
            stage.world.run(Duration.ofSeconds(1), () -> { });
        }
        Map<Integer, Sound> heard = new LinkedHashMap<>();
        evening.heard().keySet().forEach(room -> heard.put(room, stage.sound(room)));
        List<String> notes = new ArrayList<>(service.judged);
        anchored.forEach(step -> notes.add("no read for the anchored " + step.what()));
        return new Outcome(heard, service.restores, notes, List.copyOf(truth.ambiguities().keySet()));
    }

    private void betweenReadAndSend() {
        List<Step> now = List.copyOf(anchored);
        anchored.clear();
        now.forEach(this::apply);
    }

    /** The relay's own judgements that fall due: a failed station, a lost listener. */
    private void judge() {
        if (stationDiedAt >= 0 && stage.second - stationDiedAt == STATION_JUDGED && !stage.stationAlive) {
            for (Speaker speaker : stage.world.speakers) {
                if (stage.household.groups.head(speaker.number) == speaker && speaker.onRelay() && speaker.moving()) {
                    stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
                    owed(speaker.number, IdealService.AT_ONCE);
                    truth.cause(stage.household.groups.of(speaker.number), Room.Cause.STATION_FAILED);
                }
            }
        }
        lostAt.forEach((room, at) -> {
            Speaker speaker = stage.speaker(room);
            // The relay knows nothing of the speaker: a stop it was not told of is found by the read.
            if (at == stage.second && speaker.onRelay() && speaker.station == null) {
                owed(room, IdealService.AT_ONCE);
            }
        });
    }

    private void owed(int room, int lookIn) {
        truth.ourFailure(stage.household.groups.of(room), stage.world.now(), true);
        service.look(room, lookIn);
    }

    private void shown(Step step) {
        Speaker speaker = stage.speaker(step.room());
        if (!step.reportLost()) {
            stage.household.shown(step.room(), speaker.state, speaker.sounding);
            truth.stopReported(step.room());
            if (speaker.state == TransportState.STOPPED) {
                service.reportedStopped(step.room());
            }
        }
    }

    private void apply(Step step) {
        switch (step.what()) {
            case PLAY_FAVOURITE, MOVE, DECK_PAUSE, DECK_PLAY, TOGGLE_QUEUED, QUEUED_PLAY_RUNS -> press(step);
            case APP_PLAY, APP_PAUSE, APP_STOP, GIVES_UP, SPEAKER_CONNECTS, MUSIC_HEARD, SAYS_PLAYING ->
                atTheSpeaker(step);
            case STATION_DIES, STATION_RECOVERS, STATION_SLOW, STATION_OPENS, CANT_REACH_RELAY, AUDIO_ONCE ->
                atTheStation(step);
            default -> trouble(step);
        }
    }

    /** A press on the deck, or the usual move. */
    private void press(Step step) {
        int room = step.room();
        Speaker speaker = stage.speaker(room);
        List<Integer> group = stage.household.groups.of(room);
        switch (step.what()) {
            case PLAY_FAVOURITE -> favourite(speaker, group, step.arg());
            case MOVE -> move(speaker, group, step.arg());
            case DECK_PAUSE -> pause(speaker, group, step.arg());
            case DECK_PLAY -> deckPlay(speaker, group, step.arg());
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

    private void atTheSpeaker(Step step) {
        Speaker speaker = stage.speaker(step.room());
        switch (step.what()) {
            case APP_PLAY -> appPlay(speaker, stage.household.groups.of(step.room()), Address.valueOf(step.arg()));
            case APP_PAUSE -> appStop(step, TransportState.PAUSED);
            case APP_STOP -> appStop(step, TransportState.STOPPED);
            case GIVES_UP -> givesUp(step);
            case SPEAKER_CONNECTS -> stage.connect(speaker);
            case SAYS_PLAYING -> saysPlaying(step);
            default -> stage.heard(speaker);
        }
        if (!step.reportLost()) {
            service.reported(step.room());
        }
    }

    /** The speaker says PLAYING of what it played before: nothing connects and nothing sounds. */
    private void saysPlaying(Step step) {
        Speaker speaker = stage.speaker(step.room());
        speaker.state = TransportState.PLAYING;
        speaker.loading = false;
        shown(step);
    }

    private void atTheStation(Step step) {
        switch (step.what()) {
            case STATION_DIES -> {
                stage.stationAlive = false;
                stationDiedAt = stage.second;
            }
            case STATION_RECOVERS -> stage.stationAlive = true;
            case STATION_SLOW -> stage.slow = Integer.parseInt(step.arg());
            case STATION_OPENS -> stage.stationOpens();
            case CANT_REACH_RELAY -> stage.relayUnreachable = true;
            // One more buffer to the connection there was, which is then closed.
            default -> stage.cutOff(stage.speaker(step.room()), EndReason.CLIENT_CLOSED);
        }
    }

    /** What happens to the network, the process and the grouping. */
    private void trouble(Step step) {
        int room = step.room();
        Speaker speaker = stage.speaker(room);
        switch (step.what()) {
            case AWAY -> away(room);
            case BACK -> back(room, step.arg().split(" "));
            case NEXT_SEND_FAILS -> service.next = IdealService.Delivery.NEVER_ARRIVED;
            case NEXT_SEND_TIMES_OUT -> service.next = IdealService.Delivery.TIMED_OUT;
            case REFUSES_ADDRESS -> service.refuses = true;
            case SEND_LANDS -> lands(speaker);
            case LISTENER_LOST -> listenerLost(speaker, EndReason.valueOf(step.arg()));
            case SHUTDOWN -> shutting = true;
            case NEW_RUN -> newRun();
            case JOIN -> {
                stage.household.groups.join(room, Integer.parseInt(step.arg()));
                service.joined(room);
                service.regrouped(stage.household.groups.of(room));
            }
            case LEAVE_GROUP -> leave(room, step.arg().split(" "));
            default -> throw new IllegalStateException(step.what().name());
        }
    }

    private void away(int room) {
        Speaker speaker = stage.speaker(room);
        stage.away(room);
        // Section 2, OUT_OF_REACH: "while PLAYING or TRANSITIONING one of our stations".
        if (speaker.moving() && Stage.ours(speaker.uri)) {
            truth.outOfReach(stage.household.groups.of(room), stage.world.now());
        }
    }

    private void favourite(Speaker speaker, List<Integer> group, String arg) {
        String[] words = arg.split(" ");
        boolean relayed = words[0].equals("RADIO");
        String uri = relayed ? Stage.RELAY_URI : Household.FAVOURITE_URI;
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

    private void lands(Speaker speaker) {
        String uri = stage.extra(speaker.number).inFlight;
        stage.take(speaker, uri, TransportState.STOPPED);
        truth.ourFailure(stage.household.groups.of(speaker.number), stage.world.now(), true);
        service.landed(speaker.number, uri.equals(Stage.RELAY_URI) ? DUE_ALONE : DUE);
    }

    private void pause(Speaker speaker, List<Integer> group, String arg) {
        truth.pressedSilence(group, stage.world.now(), "DECK_PAUSE");
        if (arg.equals("REACHES")) {
            truth.pauseSent(group);
            truth.silenceReached(group);
            if (speaker.moving()) {
                stage.stop(speaker, TransportState.PAUSED);
                stage.household.shown(speaker.number, speaker.state, speaker.sounding);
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
            || speaker.uri.equals(Household.FAVOURITE_URI) && truth.holdsDebt(speaker.number);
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
        } else if (speaker.uri.equals(Household.FAVOURITE_URI)) {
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

    private void appPlay(Speaker speaker, List<Integer> group, Address address) {
        String uri = Stage.uri(address);
        boolean same = uri.equals(speaker.uri);
        // Section 3: "a start in the app is a change into PLAYING from STOPPED or PAUSED only".
        boolean moving = speaker.moving();
        stage.take(speaker, uri, TransportState.TRANSITIONING);
        speaker.loading = false;
        if (same && !moving) {
            truth.appPlayed(group, stage.world.now());
        } else if (!same) {
            truth.switched(group, true, stage.world.now());
        }
        if (uri.equals(Household.FAVOURITE_URI)) {
            stage.opening(speaker);
        } else {
            stage.heard(speaker);
        }
    }

    private void appStop(Step step, TransportState to) {
        stage.household.appStop(step.room(), to);
        Speaker speaker = stage.speaker(step.room());
        if (speaker.state == to) {
            stage.extra(step.room()).fed = false;
            stage.extra(step.room()).opensAt = -1;
            shown(step);
        }
    }

    private void givesUp(Step step) {
        Speaker speaker = stage.speaker(step.room());
        if (!speaker.reachable) {
            stage.household.stoppedOutOfReach(speaker);
        } else {
            truth.appStopped(stage.household.groups.of(step.room()), stage.world.now());
        }
        stage.stop(speaker, TransportState.STOPPED);
        shown(step);
    }

    private void listenerLost(Speaker speaker, EndReason reason) {
        stage.household.lost(speaker, reason);
        stage.cutOff(speaker, reason);
        lostAt.put(speaker.number, stage.second + (reason == EndReason.WRITE_STUCK ? 0 : LOSS_JUDGED));
    }

    private void back(int room, String[] words) {
        Speaker speaker = stage.speaker(room);
        speaker.reachable = true;
        TransportState state = TransportState.valueOf(words[0]);
        if (words.length > 1) {
            speaker.uri = Stage.uri(Address.valueOf(words[1]));
        }
        truth.backAndSilent(stage.household.groups.of(room));
        if (state == TransportState.STOPPED) {
            stage.stop(speaker, state);
        } else if (state == TransportState.PLAYING) {
            stage.heard(speaker);
        } else {
            stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
            speaker.state = state;
        }
        stage.household.shown(room, speaker.state, speaker.sounding);
        service.look(room, DUE);
    }

    private void shutDown() {
        shutting = false;
        service.handBack();
        for (Speaker speaker : stage.world.speakers) {
            if (speaker.onRelay()) {
                stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
            }
        }
    }

    private void newRun() {
        service.stopped = false;
        service.forget();
        lostAt.clear();
        for (Speaker speaker : stage.world.speakers) {
            truth.debtLost(speaker.number);
            if (speaker.onRelay() && speaker.moving()) {
                stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
                owed(speaker.number, 0);
                truth.cause(stage.household.groups.of(speaker.number), Room.Cause.LEFT_OVER);
            }
        }
    }

    private void leave(int room, String[] words) {
        List<Integer> before = stage.household.groups.of(room);
        boolean led = before.get(0) == room;
        boolean fed = stage.extra(room).fed;
        stage.household.groups.leave(room);
        service.regrouped(before);
        if (led && before.size() > 1) {
            int heir = before.get(1);
            stage.extra(heir).fed = fed;
            stage.speaker(heir).loading = stage.speaker(heir).state == TransportState.TRANSITIONING;
            service.handOn(room, heir);
        }
        Speaker speaker = stage.speaker(room);
        stage.stop(speaker, TransportState.valueOf(words[1]));
        speaker.uri = Stage.uri(Address.valueOf(words[0]));
        if (led && before.size() == 2 && Stage.ours(speaker.uri) && Stage.ours(stage.speaker(before.get(1)).uri)) {
            truth.pairSplit(room, before.get(1));
            service.handOn(before.get(1), room);
        }
        if (speaker.state == TransportState.PLAYING) {
            stage.heard(speaker);
        }
        stage.household.shown(room, speaker.state, speaker.sounding);
    }
}
