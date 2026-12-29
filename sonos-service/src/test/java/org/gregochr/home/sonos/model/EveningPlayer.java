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
    static final int STATION_JUDGED = 10;
    /** Seconds the relay goes on writing to a speaker that has gone, unless the evening says. */
    private static final int LINGERS = 10;
    /** Seconds with nobody connected before a closed listener is a loss. */
    private static final int LOSS_JUDGED = 30;
    /** A load with nobody connected, and one with someone or a direct one, is first looked at after these. */
    static final int DUE_ALONE = 5;
    static final int DUE = 10;

    /** Where the steps come from: a written evening's, or drawn as the evening goes. */
    interface Script {
        List<Step> at(int second, Stage stage);
    }

    /** What was heard at the end, and what the player could not do as written. */
    record Outcome(Map<Integer, Sound> heard, int restores, List<String> notes, List<String> ambiguous) {
    }

    private final Stage stage;
    private final IdealService service;
    private final Truth truth;
    private final List<Step> anchored = new ArrayList<>();
    private int stationDiedAt = -1;
    /** When the relay gives up writing to a speaker that went away. */
    private final Map<Integer, Integer> dropAt = new HashMap<>();
    private final EveningPresses presses;
    private final Map<Integer, Integer> lostAt = new HashMap<>();
    private final Map<Integer, EndReason> toldLate = new HashMap<>();
    /** The rooms playing our relay that a new run has not heard yet. */
    private final java.util.Set<Integer> unheard = new java.util.HashSet<>();
    private boolean shutting;
    private final Watcher watcher;

    private EveningPlayer(Evening evening, boolean givesWhenEither, Watcher watcher, IdealService.Flaw flaw) {
        this.watcher = watcher;
        this.stage = new Stage(evening);
        this.truth = stage.world.truth;
        this.service = new IdealService(stage, givesWhenEither);
        service.watcher = watcher;
        service.flaw = flaw;
        truth.datesFromTheEvent = flaw == IdealService.Flaw.DATES_FROM_THE_EVENT;
        service.afterRead = this::betweenReadAndSend;
        this.presses = new EveningPresses(stage, service);
    }

    /** Plays the evening; {@code givesWhenEither} is the answer taken where a named ambiguity leaves both open. */
    static Outcome play(Evening evening, boolean givesWhenEither) {
        Script written = (second, stage) -> evening.steps().stream().filter(step -> step.second() == second)
            .toList();
        return play(evening, written, givesWhenEither, new Watcher() { }, IdealService.Flaw.NONE);
    }

    /** Plays the start and end of {@code evening} with the steps {@code script} gives. */
    static Outcome play(Evening evening, Script script, boolean givesWhenEither, Watcher watcher,
            IdealService.Flaw flaw) {
        return new EveningPlayer(evening, givesWhenEither, watcher, flaw).run(evening, script);
    }

    private Outcome run(Evening evening, Script script) {
        watcher.started(stage);
        for (int second = 0; second <= evening.endSecond(); second++) {
            stage.second = second;
            stage.openDue();
            for (Step step : script.at(second, stage)) {
                if (step.anchor() == Anchor.BETWEEN_READ_AND_SEND) {
                    anchored.add(step);
                } else {
                    apply(step);
                }
            }
            judge();
            stillSounding();
            service.tick();
            if (shutting) {
                shutDown();
            }
            watcher.second(!service.stopped);
            stage.world.run(Duration.ofSeconds(1), () -> { });
        }
        Map<Integer, Sound> heard = new LinkedHashMap<>();
        evening.heard().keySet().forEach(room -> heard.put(room, stage.sound(room)));
        List<String> notes = new ArrayList<>(service.judged);
        anchored.forEach(step -> notes.add("no read for the anchored " + step.what()));
        return new Outcome(heard, service.restores, notes, List.copyOf(truth.ambiguities().keySet()));
    }

    /**
     * Version 3, section 1, LAST ALIVE's sound: "on the relay's address, when audio FROM THE STATION was last sent to a
     * listener of the room; on the station's own address" while it is PLAYING there.
     */
    private void stillSounding() {
        for (Speaker speaker : stage.world.speakers) {
            Sound sound = stage.sound(speaker.number);
            // A station that has not opened yet sends nothing to a speaker still waiting for it.
            // On its own address it is known only by what the speaker tells: nothing, while out of reach.
            boolean sent = speaker.onRelay()
                ? speaker.station != null && (speaker.state == TransportState.PLAYING || stage.slow == 0)
                : speaker.state == TransportState.PLAYING && speaker.reachable;
            if (stage.household.groups.head(speaker.number) == speaker && sent
                    && (sound == Sound.RADIO || sound == Sound.SECOND_STATION)) {
                truth.alive(stage.household.groups.of(speaker.number), stage.world.now());
                truth.knownMoving(stage.household.groups.of(speaker.number));
                stage.answered(speaker.number, speaker.uri);
            }
        }
    }

    private void betweenReadAndSend() {
        List<Step> now = List.copyOf(anchored);
        anchored.clear();
        now.forEach(this::apply);
    }

    /** The relay's own judgements that fall due: a failed station, a lost listener. */
    private void judge() {
        dropThoseAway();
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
            // A stop the relay was not told of is found by the read.
            if (at == stage.second && speaker.onRelay() && speaker.station == null) {
                if (toldLate.containsKey(room)) {
                    stage.household.lost(speaker, toldLate.remove(room));
                }
                owed(room, IdealService.AT_ONCE);
            }
        });
    }

    private void dropThoseAway() {
        dropAt.forEach((room, at) -> {
            Speaker speaker = stage.speaker(room);
            if (at == stage.second && !speaker.reachable && speaker.station != null) {
                listenerLost(speaker, EndReason.WRITE_STUCK);
            }
        });
    }

    private void owed(int room, int lookIn) {
        truth.ourFailure(stage.household.groups.of(room), stage.world.now(), true);
        service.look(room, lookIn);
    }

    private void shown(Step step) {
        Speaker speaker = stage.speaker(step.room());
        // A read in a lost report's place says the same, but for when: no stop of it is a reported one.
        boolean read = step.reportLost() && speaker.reachable && watcher.readsInPlace();
        if (!step.reportLost() || read) {
            stage.household.shown(step.room(), speaker.state, speaker.sounding);
            if (!read) {
                truth.stopReported(step.room());
            }
            if (speaker.state == TransportState.STOPPED) {
                service.reportedStopped(step.room());
            }
        }
    }

    private void apply(Step step) {
        watcher.before(step);
        perform(step);
        watcher.after(step);
    }

    private void perform(Step step) {
        switch (step.what()) {
            case PLAY_FAVOURITE, MOVE, DECK_PAUSE, DECK_PLAY, TOGGLE_QUEUED, QUEUED_PLAY_RUNS, PAUSE_QUEUED,
                QUEUED_PAUSE_RUNS, DECK_ALBUM_NEVER_REACHES,
                SEND_NEVER_ARRIVED, SEND_ANSWERED -> presses.press(step);
            case APP_PLAY, APP_PAUSE, APP_STOP, GIVES_UP, SPEAKER_CONNECTS, MUSIC_HEARD, SAYS_PLAYING, REBUFFERS ->
                atTheSpeaker(step);
            case STATION_DIES, STATION_RECOVERS, STATION_SLOW, STATION_OPENS, CANT_REACH_RELAY, AUDIO_ONCE ->
                atTheStation(step);
            default -> trouble(step);
        }
    }

    private void atTheSpeaker(Step step) {
        Speaker speaker = stage.speaker(step.room());
        switch (step.what()) {
            case APP_PLAY -> appPlay(speaker, stage.household.groups.of(step.room()), Address.valueOf(step.arg()));
            case APP_PAUSE -> appStop(step, TransportState.PAUSED);
            case APP_STOP -> appStop(step, TransportState.STOPPED);
            case GIVES_UP -> givesUp(step);
            case SPEAKER_CONNECTS -> connects(speaker);
            case REBUFFERS -> rebuffers(step);
            case SAYS_PLAYING -> saysPlaying(step);
            default -> stage.heard(speaker);
        }
        if (!step.reportLost() || watcher.readsInPlace() && stage.speaker(step.room()).reachable) {
            service.reported(step.room());
        }
    }

    /** A listener connects to a room that may say PLAYING already: that is its sound beginning. */
    private void connects(Speaker speaker) {
        stage.connect(speaker);
        if (speaker.state == TransportState.PLAYING) {
            stage.heard(speaker);
        }
    }

    /** It says TRANSITIONING and then PLAYING of what it plays: nothing connects and nothing is new. */
    private void rebuffers(Step step) {
        Speaker speaker = stage.speaker(step.room());
        speaker.state = TransportState.TRANSITIONING;
        shown(step);
        speaker.state = TransportState.PLAYING;
        shown(step);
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
            case AWAY -> away(room, step.arg());
            case BACK -> back(room, step.arg().split(" "));
            case NEXT_SEND_FAILS, NEXT_SEND_TIMES_OUT, REFUSES_ADDRESS, TAKES_LOADS, DEAD_STANDS,
                    SENDS_TIME_OUT_TAKEN ->
                sends(step);
            case SWAPS -> swaps(speaker);
            case SEND_LANDS -> presses.lands(speaker);
            case LISTENER_LOST -> lost(speaker, step.arg().split(" "));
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

    /** What becomes of the loads the service sends from here on. */
    private void sends(Step step) {
        switch (step.what()) {
            case NEXT_SEND_FAILS -> service.next = IdealService.Delivery.NEVER_ARRIVED;
            case NEXT_SEND_TIMES_OUT -> service.next = IdealService.Delivery.TIMED_OUT;
            case REFUSES_ADDRESS -> service.refuses = true;
            case TAKES_LOADS -> service.refuses = false;
            case DEAD_STANDS -> service.deadStands = true;
            default -> service.takenUnanswered = true;
        }
    }

    /** Our quiet swap: the station's own address for the relay's, no Play, and the speaker says so. */
    private void swaps(Speaker speaker) {
        stage.take(speaker, stage.extra(speaker.number).direct, TransportState.STOPPED);
        stage.household.shown(speaker.number, speaker.state, speaker.sounding);
    }

    private void away(int room, String arg) {
        Speaker speaker = stage.speaker(room);
        stage.away(room);
        if (speaker.onRelay() && speaker.station != null) {
            dropAt.put(room, stage.second + (arg.startsWith("LINGERS") ? Integer.parseInt(arg.substring(8)) : LINGERS));
        }
        // Section 2, OUT_OF_REACH: "while PLAYING or TRANSITIONING one of our stations".
        if (speaker.moving() && Stage.ours(speaker.uri)) {
            truth.outOfReach(stage.household.groups.of(room), stage.world.now());
        } else {
            truth.goesWithItsDebt(stage.household.groups.of(room));
        }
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
        if (Stage.direct(uri)) {
            stage.extra(speaker.number).direct = uri;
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

    /** In how many seconds a loss with the argument {@code arg} is judged. */
    static int judgedAfter(String arg) {
        String[] words = arg.split(" ");
        if (words.length > 1) {
            return Integer.parseInt(words[1]);
        }
        return EndReason.valueOf(words[0]) == EndReason.WRITE_STUCK ? 0 : LOSS_JUDGED;
    }

    private void lost(Speaker speaker, String[] words) {
        EndReason reason = EndReason.valueOf(words[0]);
        if (words.length == 1) {
            listenerLost(speaker, reason);
        } else {
            toldAfter(speaker, reason, Integer.parseInt(words[1]));
        }
    }

    private void toldAfter(Speaker speaker, EndReason reason, int seconds) {
        stage.cutOff(speaker, reason);
        toldLate.put(speaker.number, reason);
        lostAt.put(speaker.number, stage.second + seconds);
    }

    private void listenerLost(Speaker speaker, EndReason reason) {
        stage.household.lost(speaker, reason);
        stage.cutOff(speaker, reason);
        lostAt.put(speaker.number, stage.second + judgedAfter(reason.name()));
    }

    private void back(int room, String[] words) {
        Speaker speaker = stage.speaker(room);
        speaker.reachable = true;
        dropAt.remove(room);
        TransportState state = TransportState.valueOf(words[0]);
        boolean stale = words.length > 1 && words[1].equals("STALE");
        if (words.length > 1 && !stale) {
            speaker.uri = Stage.uri(Address.valueOf(words[1]));
        }
        truth.backAndSilent(stage.household.groups.of(room));
        if (state == TransportState.STOPPED) {
            stage.stop(speaker, state);
        } else if (stale) {
            // The connection it had is gone, and it fetches nothing.
            stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
            speaker.state = state;
        } else if (state == TransportState.PLAYING) {
            // It says so before its connection is there.
            speaker.state = state;
            stage.household.shown(room, speaker.state, speaker.sounding);
            stage.heard(speaker);
        } else {
            stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
            speaker.state = state;
        }
        stage.household.shown(room, speaker.state, speaker.sounding);
        if (unheard.remove(room) && speaker.moving() && speaker.onRelay()) {
            leftOver(speaker);
        } else {
            service.look(room, DUE);
        }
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
        toldLate.clear();
        unheard.clear();
        for (Speaker speaker : stage.world.speakers) {
            truth.debtLost(speaker.number);
            if (speaker.onRelay() && speaker.moving() && speaker.reachable) {
                leftOver(speaker);
            } else if (speaker.onRelay() && speaker.moving()) {
                unheard.add(speaker.number);
            }
        }
    }

    /** Version 3, section 2: LEFT_OVER, "a new run first hears PLAYING or TRANSITIONING on a relay address". */
    private void leftOver(Speaker speaker) {
        truth.alive(stage.household.groups.of(speaker.number), stage.world.now());
        stage.cutOff(speaker, EndReason.CLIENT_CLOSED);
        owed(speaker.number, 0);
        truth.cause(stage.household.groups.of(speaker.number), Room.Cause.LEFT_OVER);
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
            if (words.length > 2 && words[2].equals("REST_STOPPED")) {
                stage.stop(stage.speaker(heir), TransportState.STOPPED);
            }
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
