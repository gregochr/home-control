package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;

/** Plays an evening, second by second, against {@link Restore} and {@link RoomFacts}: the world, a shell of I/O. */
final class EveningPlayer implements ShellWorld {

    private static final int OPENS_IN = 3;
    private static final int LINGERS = 10;
    private static final int DEAF_AFTER = 30;
    private static final int STATION_FAILS_AFTER = 10;
    private static final long HOUR = 3600;

    /** What an evening came to. */
    record Result(Map<Integer, Sound> heard, int restores) {
    }

    private final Evening evening;
    private final Map<Integer, EveningRoom> rooms = new TreeMap<>();
    private final Book book = new Book();
    private final EveningShell shell = new EveningShell(this);
    /** What the service is told late. */
    private final Map<Long, Runnable> later = new TreeMap<>();
    private long t;
    private boolean alive = true;
    private long diedAt;
    private int slow = OPENS_IN;
    private boolean judged;
    private long judgements;
    private boolean closed;
    /** The rooms a gap asks to be read in full. */
    private final List<EveningRoom> gaps = new ArrayList<>();

    EveningPlayer(Evening evening) {
        this.evening = evening;
        // Read once the step is done: what a step has a speaker say for a moment is not what it does.
        book.onGap(name -> gaps.add(rooms.get(Integer.parseInt(name))));
    }

    @Override
    public long second() {
        return t;
    }

    @Override
    public boolean stationAlive(EveningRoom room) {
        return alive;
    }

    Result play() {
        evening.start().forEach(this::begin);
        for (t = 0; t <= evening.endSecond(); t++) {
            evening.steps().stream().filter(step -> step.second() == t).forEach(step -> {
                if (step.anchor() == Anchor.BETWEEN_READ_AND_SEND) {
                    shell.whileReading(() -> step(step));
                } else {
                    step(step);
                    gaps.forEach(shell::gapRead);
                    gaps.clear();
                }
            });
            Runnable told = later.remove(t);
            if (told != null) {
                told.run();
            }
            if (shell.closing() && !closed) {
                shell.shutdown(leaders());
                rooms.values().forEach(room -> room.listener = false);
                closed = true;
            }
            world();
            book.deliver(t);
            if (!closed) {
                leaders().forEach(shell::tick);
            }
        }
        t = evening.endSecond();
        Map<Integer, Sound> heard = new TreeMap<>();
        boolean buffered = t - diedAt < EveningRoom.BUFFER;
        rooms.values().forEach(room -> heard.put(room.number, rooms.get(room.leader).hears(t, alive, buffered)));
        return new Result(heard, shell.restores());
    }

    private List<EveningRoom> leaders() {
        return rooms.values().stream().filter(room -> room.leader == room.number).toList();
    }

    private void begin(Evening.Start start) {
        EveningRoom room = new EveningRoom(start.room(), book);
        room.leader = start.leader();
        room.address = start.address();
        room.doing = Restore.Doing.valueOf(start.state().name());
        rooms.put(room.number, room);
        if (EveningRoom.relay(room.address) && room.doing == PLAYING) {
            room.listener = true;
        }
        if (room.leader == room.number && room.doing != STOPPED) {
            // Heard an hour ago, so that every "since" has a before.
            room.report(alive, -HOUR);
        }
    }

    private long tell(EveningRoom room, RoomEvent event) {
        return room.tell(event, t);
    }

    private void judge(EveningRoom room, Restore.Cause cause, long since) {
        room.judge(cause, ++judgements, since, alive, t);
    }

    /** A speaker told to play what it holds. */
    private void startPlaying(EveningRoom room) {
        boolean opens = !EveningRoom.radio(room.address) || alive && slow <= OPENS_IN && !room.refuses;
        if (EveningRoom.relay(room.address)) {
            opens &= !room.cantReach;
        }
        if (opens) {
            room.connect(alive, t);
            room.doing = PLAYING;
        } else {
            // It tried and could not: it does not try again of itself.
            room.doing = TRANSITIONING;
            room.opening = false;
        }
        room.report(alive, t);
    }

    @Override
    public void trace(EveningRoom room, String what) {
        if (Boolean.getBoolean("evening.trace")) {
            System.out.println(evening.id() + " " + t + " room " + room.number + " " + what);
        }
    }

    private void step(Step step) {
        EveningRoom room = rooms.get(step.room());
        trace(room, step.what() + " " + step.arg() + (step.reportLost() ? " (lost)" : ""));
        EveningRoom leader = rooms.get(room.leader);
        String[] words = step.arg().split(" ");
        switch (step.what()) {
            case PLAY_FAVOURITE, MOVE, DECK_PAUSE, DECK_PLAY, TOGGLE_QUEUED, QUEUED_PLAY_RUNS, PAUSE_QUEUED,
                QUEUED_PAUSE_RUNS -> asked(leader, step, words);
            case SPEAKER_CONNECTS, MUSIC_HEARD, SAYS_PLAYING, GIVES_UP, APP_PLAY, APP_PAUSE, APP_STOP, AWAY, BACK,
                SEND_LANDS, REBUFFERS -> speaker(leader, step, words);
            case LATE_REPORT -> leader.lateReport(Address.valueOf(words[0]), Restore.Doing.valueOf(words[1]),
                words.length == 2, alive, t);
            case NEXT_READ_FAILS -> leader.readFails = true;
            case SPEAKER_CHECK -> shell.check(leader);
            case AUDIO_ONCE, CANT_REACH_RELAY, LISTENER_LOST -> listener(leader, step, words);
            case STATION_DIES, STATION_RECOVERS, STATION_SLOW, STATION_OPENS -> station(step, words);
            case DECK_ALBUM_NEVER_REACHES -> {
                press(leader, true);
                leader.albumNeverReaches(t);
            }
            case NEXT_SEND_FAILS, SEND_ANSWERED, SEND_NEVER_ARRIVED, NEXT_SEND_TIMES_OUT, REFUSES_ADDRESS,
                SENDS_TIME_OUT_TAKEN, TAKES_LOADS, DEAD_STANDS -> leader.sends(step.what(), t);
            default -> household(room, step, words);
        }
    }

    /** The process and the groups. */
    private void household(EveningRoom room, Step step, String[] words) {
        switch (step.what()) {
            case SHUTDOWN -> shell.close();
            case SWAPS -> shell.swap(rooms.get(room.leader));
            case NEW_RUN -> newRun(rooms.get(room.leader));
            case JOIN -> {
                room.leader = Integer.parseInt(words[0]);
                tell(room, new RoomEvent.Joined(words[0]));
            }
            default -> leave(room, words);
        }
    }

    /** What is asked of the service. */
    private void asked(EveningRoom leader, Step step, String[] words) {
        switch (step.what()) {
            case PLAY_FAVOURITE -> favourite(leader, switch (words[0]) {
                case "RADIO" -> Address.RADIO_RELAY;
                case "SECOND" -> Address.SECOND_RELAY;
                default -> Address.RADIO_DIRECT;
            }, words[1]);
            case MOVE -> move(leader, words[0], step.reportLost());
            case DECK_PAUSE -> {
                long press = press(leader, false);
                if (!words[0].equals("NEVER_REACHES")) {
                    pauseRuns(leader, press, step, words[0]);
                }
            }
            case DECK_PLAY -> deckPlay(leader, words[0]);
            case PAUSE_QUEUED, TOGGLE_QUEUED -> {
                leader.queued = press(leader, false, step.what() == Evening.What.TOGGLE_QUEUED);
                tell(leader, new RoomEvent.Waiting(true));
            }
            case QUEUED_PAUSE_RUNS -> {
                tell(leader, new RoomEvent.Waiting(false));
                pauseRuns(leader, leader.queued, step, words[0]);
            }
            default -> {
                tell(leader, new RoomEvent.Waiting(false));
                ran(leader, leader.queued, RoomEvent.Did.PLAYED);
                long load = leader.plainPlay(RoomFacts.NEVER, t);
                leader.answered(load, Restore.Delivery.ANSWERED, false, t);
                startPlaying(leader);
            }
        }
    }

    /** A transport press; a plain play of a room with sound is heard at once. */
    private long press(EveningRoom room, boolean music) {
        return press(room, music, false);
    }

    private long press(EveningRoom room, boolean music, boolean playOrPause) {
        return tell(room, new RoomEvent.Press(music, music && room.sounds(alive, t), playOrPause));
    }

    private void ran(EveningRoom room, long press, RoomEvent.Did did) {
        room.book.tell(room.name(), press, new RoomEvent.PressRan(press, did), t);
    }

    private void pauseRuns(EveningRoom room, long press, Step step, String how) {
        if (room.doing != PLAYING && room.doing != TRANSITIONING) {
            ran(room, press, RoomEvent.Did.NOTHING);
            return;
        }
        ran(room, press, RoomEvent.Did.PAUSED);
        become(room, how.equals("REACHES") ? PAUSED : STOPPED, step);
    }

    private void deckPlay(EveningRoom leader, String word) {
        boolean reaches = word.equals("REACHES");
        long press = press(leader, true);
        leader.notBefore = 0;
        if (word.equals("NEVER_REACHES")) {
            return;
        }
        // Sent, so armed, whatever becomes of the call.
        ran(leader, press, RoomEvent.Did.PLAYED);
        long load = leader.plainPlay(EveningRoom.at(t), t);
        leader.answered(load, reaches ? Restore.Delivery.ANSWERED : Restore.Delivery.UNSURE, false, t);
        if (reaches && leader.doing != PLAYING) {
            startPlaying(leader);
        }
    }

    /** What the speaker does, or has done to it in the maker's app. */
    private void speaker(EveningRoom leader, Step step, String[] words) {
        switch (step.what()) {
            case SPEAKER_CONNECTS -> leader.connect(alive, t);
            case MUSIC_HEARD -> {
                leader.connect(alive, t);
                leader.doing = PLAYING;
                leader.opening = false;
                leader.report(alive, t);
            }
            case SAYS_PLAYING -> {
                Restore.Doing is = leader.doing;
                leader.doing = PLAYING;
                leader.report(alive, t);
                leader.doing = is;
            }
            case GIVES_UP, APP_STOP -> {
                leader.drop(Restore.Ended.BY_SPEAKER);
                become(leader, STOPPED, step);
            }
            case APP_PAUSE -> become(leader, PAUSED, step);
            case APP_PLAY -> appPlay(leader, step, Address.valueOf(words[0]));
            case REBUFFERS -> {
                leader.doing = TRANSITIONING;
                leader.report(alive, t);
                leader.doing = PLAYING;
                leader.report(alive, t);
            }
            case AWAY -> { // The relay writes into the dead connection for a while before it gives it up.
                leader.offline(alive, t, words[0].equals("UNTOLD") ? Long.parseLong(words[1]) : 0);
                leader.reachable = false;
                leader.lingerUntil = t + (words[0].equals("LINGERS") ? Long.parseLong(words[1]) : LINGERS);
            }
            case BACK -> back(leader, words);
            default -> {
                leader.drop(Restore.Ended.BY_SPEAKER);
                leader.address = leader.landing;
                become(leader, STOPPED, step);
            }
        }
    }

    private void appPlay(EveningRoom leader, Step step, Address chosen) {
        leader.drop(Restore.Ended.BY_SPEAKER);
        leader.address = chosen;
        leader.opening = false;
        leader.doing = PLAYING;
        leader.connect(alive, t);
        report(leader, step.reportLost());
    }

    private void listener(EveningRoom leader, Step step, String[] words) {
        switch (step.what()) {
            case AUDIO_ONCE -> {
                leader.lastAudio = t;
                leader.drop(Restore.Ended.STATION);
            }
            case CANT_REACH_RELAY -> {
                leader.cantReach = true;
                leader.drop(Restore.Ended.STUCK);
            }
            default -> {
                boolean stuck = words[0].equals("WRITE_STUCK");
                leader.drop(stuck ? Restore.Ended.STUCK : Restore.Ended.BY_SPEAKER);
                if (words.length > 1) {
                    long lost = t;
                    leader.untoldUntil = t + Integer.parseInt(words[1]);
                    later.put(leader.untoldUntil, () -> judge(leader, Restore.Cause.LISTENER_LOST, lost));
                } else if (stuck) {
                    judge(leader, Restore.Cause.LISTENER_LOST, t);
                }
            }
        }
    }

    private void station(Step step, String[] words) {
        switch (step.what()) {
            case STATION_DIES -> {
                alive = false;
                diedAt = t;
                judged = false;
            }
            case STATION_RECOVERS -> alive = true;
            case STATION_SLOW -> slow = Integer.parseInt(words[0]);
            default -> slow = OPENS_IN;
        }
    }

    private void become(EveningRoom room, Restore.Doing doing, Step step) {
        room.doing = doing;
        room.opening = false;
        report(room, step.reportLost());
    }

    private void report(EveningRoom room, boolean lost) {
        if (lost) {
            room.reportLost();
        } else {
            room.report(alive, t);
        }
    }


    private void favourite(EveningRoom room, Address target, String answer) {
        long press = tell(room, new RoomEvent.Press(true, false, false));
        ran(room, press, RoomEvent.Did.PLAYED);
        room.notBefore = 0;
        long load = room.sent(By.PRESS, target, EveningRoom.at(t), t);
        if (answer.equals("SENT")) {
            room.out = load;
            return;
        }
        if (answer.equals("TIMES_OUT")) {
            room.landing = target;
            room.answered(load, Restore.Delivery.UNSURE, false, t);
            return;
        }
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = target;
        room.opening = false;
        room.doing = answer.equals("ANSWERED") ? TRANSITIONING : STOPPED;
        room.answered(load, answer.equals("ANSWERED") ? Restore.Delivery.ANSWERED : Restore.Delivery.UNSURE, false, t);
        room.report(alive, t);
    }

    private void move(EveningRoom room, String answer, boolean reportLost) {
        long load = room.sent(By.MOVE, Address.RADIO_RELAY, RoomFacts.NEVER, t);
        if (answer.equals("TIMES_OUT")) {
            room.landing = Address.RADIO_RELAY;
            room.answered(load, Restore.Delivery.UNSURE, false, t);
            return;
        }
        room.address = Address.RADIO_RELAY;
        room.doing = TRANSITIONING;
        room.answered(load, Restore.Delivery.ANSWERED, false, t);
        report(room, reportLost);
    }

    private void back(EveningRoom room, String[] words) {
        room.reachable = true;
        room.unreadSinceSpell = true;
        room.doing = Restore.Doing.valueOf(words[0]);
        if (words.length > 1 && !words[1].equals("STALE")) {
            room.address = Address.valueOf(words[1]);
        }
        // As a real speaker does: it says it plays, and only then fetches.
        room.report(alive, t);
        // One that only says so, on the connection it had, fetches nothing.
        if (room.doing == PLAYING && !(words.length > 1 && words[1].equals("STALE"))) {
            room.connect(alive, t);
        }
    }

    private void newRun(EveningRoom room) {
        book.forget();
        closed = false;
        shell.restart();
        room.listener = false;
        room.report(alive, t, true);
        if (room.address == Address.RADIO_RELAY && (room.doing == PLAYING || room.doing == TRANSITIONING)) {
            judge(room, Restore.Cause.LEFT_OVER, t);
        }
    }

    private void leave(EveningRoom leaver, String[] words) {
        String how = words.length > 2 ? words[2] : "";
        List<EveningRoom> rest = rooms.values().stream()
            .filter(room -> room != leaver && room.leader == leaver.leader).toList();
        EveningRoom next = rest.getFirst();
        next.address = leaver.address;
        next.doing = how.endsWith("STOPPED") || how.equals("HEIR_LATE") ? STOPPED : leaver.doing;
        next.opening = leaver.opening;
        next.openFrom = leaver.openFrom;
        next.said = leaver.said;
        rest.forEach(room -> room.leader = next.number);
        leaver.leader = leaver.number;
        leaver.address = Address.valueOf(words[0]);
        leaver.doing = Restore.Doing.valueOf(words[1]);
        leaver.opening = false;
        // The debt goes to whoever leads the rest, but that a pair split in two on our address keeps it where it was.
        boolean stays = rest.size() == 1 && EveningRoom.radio(leaver.address) && EveningRoom.radio(next.address);
        leaver.heir = next;
        new EveningSplit(leaver, next, stays, this::tell).told(how, t, later);
        leaver.report(alive, t);
        next.report(alive, t);
    }

    /** What happens with no one's doing. */
    private void world() {
        rooms.values().forEach(room -> {
            room.lingers(t);
            opens(room);
            if (room.listener && alive) {
                room.lastAudio = t;
            }
            if (!closed && room.leader == room.number) {
                watch(room);
            }
        });
    }

    private void opens(EveningRoom room) {
        boolean due = room.opening && room.reachable && !room.refuses && t - room.openFrom >= slow;
        if (!due || !alive) {
            return;
        }
        room.opening = false;
        if (!EveningRoom.relay(room.address) || !room.cantReach) {
            room.connect(alive, t);
            room.doing = PLAYING;
            room.report(alive, t);
        }
    }

    /** What the service's tick judges of a room on the relay. */
    private void watch(EveningRoom room) {
        boolean relayed = room.reachable && EveningRoom.relay(room.address);
        if (relayed && !alive) {
            watchStation(room);
        }
        if (!relayed || room.listener || room.said != PLAYING || t <= room.untoldUntil) {
            room.deafSince = null;
        } else if (room.deafSince == null) {
            room.deafSince = t;
        } else if (t - room.deafSince == DEAF_AFTER) {
            judge(room, Restore.Cause.LISTENER_LOST, room.deafSince);
        }
    }

    private void watchStation(EveningRoom room) {
        boolean on = room.said == PLAYING || room.said == TRANSITIONING;
        if (!judged && on && t - diedAt >= STATION_FAILS_AFTER) {
            judged = true;
            judge(room, Restore.Cause.STATION_FAILED, t);
        }
    }
}
