package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;

/**
 * Writes an evening's {@link Diary} from the steps given and what the household then does: it asks the stage what the
 * speakers hold and sound, and nothing of the service or of {@link Truth}.
 */
final class EveningDiary implements Watcher {

    /** Seconds a speaker needs to open an address, when the station is not slow. */
    private static final int OPENS = 3;
    private static final Duration REGROUPING = Duration.ofSeconds(10);
    private static final int SLOWEST = 60;

    final Diary diary = new Diary();
    private Stage stage;
    private long epoch;
    /** What this test saw the service send. */
    final List<String> sends = new ArrayList<>();
    /** The rooms playing our relay that a new run has not heard yet. */
    private final Set<Integer> unheard = new HashSet<>();
    /** The run that is ending did so by a shutdown. */
    private long shutDownAt;
    private boolean shutDown;
    /** How often a station stopped by itself on its own address, and an old call landed after a newer load. */
    int stoppedByItself;
    int oldCalls;
    /** Restores taken onto a dead station that stands stopped, after a press not yet heard and with none. */
    int deadAfterPress;
    int deadWithout;
    private boolean deadStands;
    /** Speakers that went away with a call unanswered, and sends refused because the speaker was away. */
    int diedWithACallOut;
    int refusedAsAway;
    /** The favourite whose call is out, by the speaker it went to. */
    private final Map<Integer, Long> out = new HashMap<>();
    /** The press that waits, by room. */
    private final Map<Integer, Long> queued = new HashMap<>();
    /** When the group of a room last changed. */
    private final Map<Integer, Long> regrouped = new HashMap<>();
    /** The address of a call that timed out and may yet land, and whether it has been made stale. */
    private static final long LANDS_LATE = Duration.ofMinutes(10).toNanos();
    private final Map<Integer, String> inFlight = new HashMap<>();
    private final Map<Integer, Long> sentAt = new HashMap<>();
    private final Map<Integer, Boolean> stale = new HashMap<>();
    private boolean nextFails;
    private boolean refuses;
    /** What the speaker was before the step that is being played. */
    private boolean wasMoving;
    private boolean wasPaused;
    private boolean wasLed;
    private List<Integer> before = List.of();

    @Override
    public void started(Stage started) {
        this.stage = started;
        long now = now();
        epoch = now;
        for (Speaker speaker : stage.world.speakers) {
            if (stage.household.groups.head(speaker.number) == speaker && speaker.state == TransportState.PLAYING
                    && Stage.ours(speaker.uri)) {
                List<Integer> group = group(speaker.number);
                long hour = now - Duration.ofHours(1).toNanos();
                long id = diary.pressed(group, true, hour);
                diary.ran(group, id, true, hour);
                diary.asked(group, hour);
                diary.sounded(group, false, true, now);
            }
        }
    }

    /** A time as the evening's second. */
    long second(long at) {
        return Duration.ofNanos(at - epoch).toSeconds();
    }

    private long now() {
        return stage.world.now();
    }

    private List<Integer> group(int room) {
        return stage.household.groups.of(room);
    }

    @Override
    public void before(Step step) {
        Speaker speaker = stage.speaker(step.room());
        wasMoving = speaker.moving();
        wasPaused = speaker.state == TransportState.PAUSED;
        before = group(step.room());
        wasLed = before.get(0) == step.room();
    }

    @Override
    public void after(Step step) {
        int room = step.room();
        List<Integer> group = group(room);
        Speaker speaker = stage.speaker(room);
        long now = now();
        switch (step.what()) {
            case PLAY_FAVOURITE, SEND_ANSWERED, DECK_PAUSE, DECK_PLAY, DECK_ALBUM_NEVER_REACHES, PAUSE_QUEUED,
                TOGGLE_QUEUED, QUEUED_PAUSE_RUNS, QUEUED_PLAY_RUNS -> pressed(step, group, speaker, now);
            case APP_PLAY -> appPlay(group, step.arg(), now);
            case APP_PAUSE -> stopped(step, group, speaker, TransportState.PAUSED, now);
            case APP_STOP -> stopped(step, group, speaker, TransportState.STOPPED, now);
            case GIVES_UP -> {
                // Only on the station's own address can nobody tell this from a person's stop.
                if (wasMoving && Stage.direct(speaker.uri)) {
                    diary.gaveUp(group, now);
                    stoppedByItself++;
                }
            }
            default -> trouble(step, group, speaker, now);
        }
        dies(step, speaker);
        if (!step.reportLost() && speaker.reachable) {
            diary.read(room, now);
        }
    }

    private void dies(Step step, Speaker speaker) {
        if (step.what() == What.AWAY && inFlight.containsKey(speaker.number)) {
            diedWithACallOut++;
        }
        if (step.what() == What.SEND_NEVER_ARRIVED && !speaker.reachable) {
            refusedAsAway++;
        }
    }

    /** A press of the deck, or what becomes of one. */
    private void pressed(Step step, List<Integer> group, Speaker speaker, long now) {
        int room = step.room();
        switch (step.what()) {
            case PLAY_FAVOURITE -> favourite(group, speaker, step.arg().split(" "), now);
            case DECK_PAUSE -> deckPause(group, step.arg(), now);
            case DECK_PLAY -> deckPlay(group, speaker, step.arg(), now);
            case DECK_ALBUM_NEVER_REACHES -> diary.pressed(group, true, now);
            case SEND_ANSWERED -> {
                diary.ran(group, out.get(room), true, now);
                diary.asked(group, now);
            }
            case PAUSE_QUEUED, TOGGLE_QUEUED -> queued.put(room, diary.pressed(group, false, now));
            case QUEUED_PAUSE_RUNS -> diary.ran(group, queued.get(room), false, now);
            default -> {
                diary.ran(group, queued.get(room), true, now);
                playRan(group, speaker, now);
            }
        }
    }

    private void deckPause(List<Integer> group, String arg, long now) {
        long id = diary.pressed(group, false, now);
        if (arg.startsWith("REACHES")) {
            diary.ran(group, id, false, now);
        }
    }

    /** A plain play ran on a speaker holding one of our addresses. */
    private void playRan(List<Integer> group, Speaker speaker, long now) {
        if (Stage.ours(speaker.uri)) {
            diary.askedByPlay(group, Stage.direct(speaker.uri), now);
        }
    }

    private void favourite(List<Integer> group, Speaker speaker, String[] words, long now) {
        long id = diary.pressed(group, true, now);
        if (words[1].equals("SENT")) {
            out.put(speaker.number, id);
            return;
        }
        diary.ran(group, id, true, now);
        diary.asked(group, now);
        int number = speaker.number;
        String uri = words[0].equals("SECOND") ? Stage.SECOND_RELAY_URI
            : words[0].equals("RADIO") ? Stage.RELAY_URI : Household.FAVOURITE_URI;
        if (words[1].equals("TIMES_OUT")) {
            inFlight.put(number, uri);
            sentAt.put(number, now);
            stale.put(number, false);
        } else if (words[1].equals("ANSWERED") && uri.equals(inFlight.get(number))) {
            stale.put(number, true);
        }
    }

    private void deckPlay(List<Integer> group, Speaker speaker, String arg, long now) {
        long id = diary.pressed(group, true, now);
        if (!arg.equals("NEVER_REACHES")) {
            diary.ran(group, id, true, now);
            playRan(group, speaker, now);
        }
    }

    private void appPlay(List<Integer> group, String address, long now) {
        boolean ours = Stage.ours(Stage.uri(Evening.Address.valueOf(address)));
        diary.acted(group, true, false, false, false, now);
        if (ours) {
            diary.asked(group, now);
            diary.good(group, now);
        } else {
            diary.chose(group);
        }
    }

    private void stopped(Step step, List<Integer> group, Speaker speaker, TransportState to, long now) {
        boolean something = wasMoving || to == TransportState.STOPPED && wasPaused;
        if (something && speaker.state == to) {
            diary.acted(group, false, to == TransportState.STOPPED, step.reportLost(), !speaker.reachable, now);
            if (speaker.holdsReplaced() && !speaker.onRelay()) {
                diary.onReplaced(group);
            }
        }
    }

    /** What happens to the network, the process and the grouping. */
    private void trouble(Step step, List<Integer> group, Speaker speaker, long now) {
        switch (step.what()) {
            case STATION_DIES -> stationDies(now);
            case MOVE, SPEAKER_CONNECTS -> move(step, group, speaker);
            case BACK -> back(group, speaker, now);
            case AWAY -> {
                diary.trouble(group, now);
                diary.failed(group);
            }
            case LISTENER_LOST -> listenerLost(group, now);
            case SHUTDOWN -> shutDown();
            case NEW_RUN -> newRun(now);
            case SEND_LANDS -> lands(group, speaker, now);
            case NEXT_SEND_FAILS, NEXT_SEND_TIMES_OUT, REFUSES_ADDRESS, SENDS_TIME_OUT_TAKEN, TAKES_LOADS,
                DEAD_STANDS ->
                sends(step.what());
            case JOIN -> {
                diary.joined(step.room(), stage.household.groups.head(step.room()).number);
                group.forEach(each -> regrouped.put(each, now));
            }
            case LEAVE_GROUP -> leave(step.room(), now);
            default -> {
            }
        }
    }

    /** The run ends: a leader out of reach cannot be handed anything, whatever its group is owed. */
    private void shutDown() {
        shutDown = true;
        shutDownAt = now();
        stage.world.speakers.stream()
            .filter(each -> stage.household.groups.head(each.number) == each && !each.reachable)
            .forEach(each -> diary.undelivered(group(each.number), now()));
    }

    /** What becomes of the loads from here on, as far as the world's being able to play goes. */
    private void sends(What what) {
        if (what == What.DEAD_STANDS) {
            deadStands = true;
        } else if (what == What.NEXT_SEND_FAILS || what == What.NEXT_SEND_TIMES_OUT) {
            nextFails = true;
        } else {
            refuses = what != What.TAKES_LOADS;
        }
    }

    private void stationDies(long now) {
        everyRoom(now);
        stage.world.speakers.forEach(each -> diary.failed(List.of(each.number)));
    }

    /** The usual move, and whether anybody has since connected. */
    private void move(Step step, List<Integer> group, Speaker speaker) {
        diary.moved(group, step.what() == What.SPEAKER_CONNECTS);
        if (step.arg().equals("TIMES_OUT")) {
            inFlight.put(speaker.number, Stage.RELAY_URI);
            sentAt.put(speaker.number, now());
            stale.put(speaker.number, false);
        }
    }

    private void listenerLost(List<Integer> group, long now) {
        diary.trouble(group, now);
        diary.failed(group);
    }

    private void everyRoom(long now) {
        stage.world.speakers.forEach(each -> diary.trouble(List.of(each.number), now));
    }

    private void newRun(long now) {
        everyRoom(now);
        queued.clear();
        stage.world.speakers.stream()
            .filter(each -> stage.household.groups.head(each.number) == each)
            .forEach(each -> startsOver(each, now));
        shutDown = false;
    }

    /** What the new run makes of a room that leads, at its start. */
    private void startsOver(Speaker speaker, long now) {
        boolean heard = speaker.moving() && speaker.reachable && Stage.ours(speaker.uri);
        // "A new run hearing the room PLAYING or TRANSITIONING at its start."
        if (heard) {
            diary.good(group(speaker.number), now);
            diary.failed(group(speaker.number));
        } else if (speaker.moving() && !speaker.reachable && speaker.onRelay()) {
            unheard.add(speaker.number);
        }
        if (!shutDown) {
            diary.killed(group(speaker.number));
        }
        // "A debt open when a run ended WITHOUT a shutdown (the memory is gone)".
        if (!shutDown && (!heard || !speaker.onRelay())) {
            diary.forgot(group(speaker.number));
        }
    }

    /** A speaker the new run could not reach at its start is first heard now. */
    private void back(List<Integer> group, Speaker speaker, long now) {
        diary.cameBack(group, now);
        if (unheard.remove(speaker.number) && speaker.moving() && speaker.onRelay()) {
            diary.good(group, now);
            diary.heard(group);
        }
    }

    private void lands(List<Integer> group, Speaker speaker, long now) {
        if (stale.getOrDefault(speaker.number, false)) {
            diary.staleLanded(group, now);
            oldCalls++;
        } else {
            diary.good(group, now);
        }
        // A call of a run that has ended (not one that lands while it is still shutting down) and leaves the room
        // STOPPED: the new run swaps the address quietly and never plays.
        if (shutDown && now - shutDownAt > 0 && speaker.state == TransportState.STOPPED) {
            diary.landedAfterTheRun(group, now);
        }
        // "Lands more than 10 minutes after its send (the silence it brings, never music)".
        if (now - sentAt.getOrDefault(speaker.number, now) > LANDS_LATE && speaker.state == TransportState.STOPPED) {
            diary.landedLate(group, now);
        }
        inFlight.remove(speaker.number);
    }

    private void leave(int room, long now) {
        List<Integer> others = new ArrayList<>(before);
        others.remove(Integer.valueOf(room));
        if (wasLed && !others.isEmpty()) {
            diary.left(room, others, now);
        }
        diary.chose(List.of(room));
        // Section 4: "a pair split in two" that both hold our address leaves the debt with the leader it belongs to.
        if (wasLed && before.size() == 2 && Stage.ours(stage.speaker(room).uri)
                && Stage.ours(stage.speaker(others.get(0)).uri)) {
            diary.chose(others);
        }
        before.forEach(each -> regrouped.put(each, now));
    }

    @Override
    public void restore(int room, IdealService.Delivery delivery, boolean handBack) {
        nextFails = false;
        sends.add("restore room " + room + " " + delivery + (handBack ? " (hand back)" : "") + " at " + second(now()));
        // "Send failed or unanswered": the memory ends with the run.
        if (handBack && delivery != IdealService.Delivery.DONE) {
            diary.undelivered(group(room), now());
        }
        if (deadStands && !stage.stationAlive && delivery == IdealService.Delivery.DONE) {
            boolean press = diary.unheardPress(room, now());
            deadAfterPress += press ? 1 : 0;
            deadWithout += press ? 0 : 1;
        }
        diary.load(room, now(), delivery != IdealService.Delivery.NEVER_ARRIVED,
            delivery == IdealService.Delivery.DONE, handBack, stage.speaker(room).state == TransportState.STOPPED);
    }

    @Override
    public void read(int room) {
        diary.read(room, now());
    }

    @Override
    public void second(boolean running) {
        long now = now();
        for (Speaker speaker : stage.world.speakers) {
            if (stage.household.groups.head(speaker.number) == speaker) {
                leads(speaker, running, now);
            }
        }
    }

    /** One second of a room that leads. */
    private void leads(Speaker speaker, boolean running, long now) {
        int number = speaker.number;
        Sound sound = stage.sound(number);
        // Section 1, SOUND: "PLAYING" and audio; one still TRANSITIONING does not sound.
        boolean sounding = (sound == Sound.RADIO || sound == Sound.SECOND_STATION)
            && speaker.state == TransportState.PLAYING;
        if (sounding) {
            sounds(speaker, now);
        }
        boolean settled = now - regrouped.getOrDefault(number, Long.MIN_VALUE / 2) >= REGROUPING.toNanos();
        // A station that takes longer than any load is given to open cannot play it.
        boolean able = running && speaker.reachable && !refuses && !nextFails && stage.stationAlive && settled
            && stage.slow <= SLOWEST;
        diary.stretch(number, now, able, sounding, elsewhere(speaker),
            Duration.ofSeconds(Math.max(OPENS, stage.slow)).toNanos());
    }

    /**
     * "No other choice": what is not ours was chosen, but for what an unsure load of ours left standing. A speaker that
     * stands empty has forgotten what it held; nobody chose that.
     */
    private static boolean elsewhere(Speaker speaker) {
        return !Stage.ours(speaker.uri)
            && (speaker.moving() || !speaker.holdsReplaced() && !speaker.uri.isEmpty());
    }

    private void sounds(Speaker speaker, long now) {
        int number = speaker.number;
        boolean loaded = !speaker.holdsReplaced() && (!speaker.onRelay() || speaker.station != null
            && speaker.station.connectedSince(speaker.address, diary.pressedAt(number)));
        diary.sounded(group(number), !speaker.reachable && !speaker.onRelay(), loaded, now);
        // What sounds out of reach tells the service nothing: the failure is still pending for it.
        if (speaker.reachable) {
            diary.recovered(group(number));
        }
        if (speaker.uri.equals(inFlight.get(number))) {
            stale.put(number, true);
        }
    }
}
