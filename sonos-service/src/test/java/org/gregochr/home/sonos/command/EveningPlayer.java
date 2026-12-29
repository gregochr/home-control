package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.gregochr.home.sonos.command.RoomEvent.By;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;

/**
 * Plays an evening, second by second, against {@link Restore} and {@link RoomFacts}: the world, and a shell that only
 * does I/O.
 */
final class EveningPlayer {

    /** How long a speaker plays on once no audio comes. */
    private static final int BUFFER = 20;
    private static final int OPENS_IN = 3;
    private static final int DEAF_AFTER = 30;
    private static final int STATION_FAILS_AFTER = 10;
    private static final long HOUR = 3600;

    /** What an evening came to. */
    record Result(Map<Integer, Sound> heard, int restores) {
    }

    private final Evening evening;
    private final Map<Integer, EveningRoom> rooms = new TreeMap<>();
    private final EveningShell shell = new EveningShell(this);
    /** What the service is told later than it happened. */
    private final Map<Long, Runnable> later = new TreeMap<>();
    private long t;
    private boolean alive = true;
    private long diedAt;
    private int slow = OPENS_IN;
    private boolean judged;
    private long judgements;
    private boolean closed;

    EveningPlayer(Evening evening) {
        this.evening = evening;
    }

    long second() {
        return t;
    }

    boolean stationAlive() {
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
            if (!closed) {
                leaders().forEach(shell::tick);
            }
        }
        t = evening.endSecond();
        Map<Integer, Sound> heard = new TreeMap<>();
        rooms.values().forEach(room -> heard.put(room.number, sound(rooms.get(room.leader))));
        return new Result(heard, shell.restores());
    }

    private List<EveningRoom> leaders() {
        return rooms.values().stream().filter(room -> room.leader == room.number).toList();
    }

    private void begin(Evening.Start start) {
        EveningRoom room = new EveningRoom(start.room());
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

    private void report(EveningRoom room) {
        room.report(alive, t);
    }

    private void tell(EveningRoom room, RoomEvent event) {
        room.tell(event, t);
    }

    private void judge(EveningRoom room, Restore.Cause cause) {
        room.judge(cause, ++judgements, t);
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
        report(room);
    }

    void trace(EveningRoom room, String what) {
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
            case AUDIO_ONCE, CANT_REACH_RELAY, LISTENER_LOST -> listener(leader, step, words);
            case STATION_DIES, STATION_RECOVERS, STATION_SLOW, STATION_OPENS -> station(step, words);
            case NEXT_SEND_FAILS -> leader.sendFails = true;
            case NEXT_SEND_TIMES_OUT -> leader.sendTimesOut = true;
            case REFUSES_ADDRESS -> leader.refuses = true;
            case SENDS_TIME_OUT_TAKEN -> leader.sendsTimeOutTaken = true;
            case SHUTDOWN -> shell.close();
            case NEW_RUN -> newRun(leader);
            case JOIN -> room.leader = Integer.parseInt(words[0]);
            case LEAVE_GROUP -> leave(room, words);
        }
    }

    /** What is asked of the service. */
    private void asked(EveningRoom leader, Step step, String[] words) {
        switch (step.what()) {
            case PLAY_FAVOURITE -> press(leader, switch (words[0]) {
                case "RADIO" -> Address.RADIO_RELAY;
                case "SECOND" -> Address.SECOND_RELAY;
                default -> Address.RADIO_DIRECT;
            }, words[1]);
            case MOVE -> move(leader, words[0]);
            case DECK_PAUSE -> {
                boolean reaches = !words[0].equals("NEVER_REACHES");
                tell(leader, new RoomEvent.Press(false, reaches));
                if (reaches) {
                    become(leader, words[0].equals("REACHES") ? PAUSED : STOPPED, step);
                }
            }
            case PAUSE_QUEUED -> {
                tell(leader, new RoomEvent.Press(false, false));
                tell(leader, new RoomEvent.Waiting(true));
            }
            case QUEUED_PAUSE_RUNS -> {
                tell(leader, new RoomEvent.Waiting(false));
                tell(leader, new RoomEvent.Press(false, true));
                become(leader, words[0].equals("REACHES") ? PAUSED : STOPPED, step);
            }
            case DECK_PLAY -> deckPlay(leader, words[0]);
            case TOGGLE_QUEUED -> {
                tell(leader, new RoomEvent.Press(false, false));
                tell(leader, new RoomEvent.Waiting(true));
            }
            default -> {
                tell(leader, new RoomEvent.Waiting(false));
                tell(leader, new RoomEvent.Press(true, true));
                leader.plainPlay(t);
                startPlaying(leader);
            }
        }
    }

    private void deckPlay(EveningRoom leader, String word) {
        boolean reaches = word.equals("REACHES");
        tell(leader, new RoomEvent.Press(true, reaches));
        leader.notBefore = 0;
        if (!word.equals("NEVER_REACHES")) {
            // Sent, so armed, whatever becomes of the call.
            leader.plainPlay(t);
        }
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
                report(leader);
            }
            case SAYS_PLAYING -> {
                Restore.Doing is = leader.doing;
                leader.doing = PLAYING;
                report(leader);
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
                report(leader);
                leader.doing = PLAYING;
                report(leader);
            }
            case AWAY -> {
                leader.offline(t);
                leader.reachable = false;
                if (words[0].equals("LINGERS")) {
                    leader.lingerUntil = t + Long.parseLong(words[1]);
                } else {
                    leader.drop(Restore.Ended.STUCK);
                }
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
        if (!step.reportLost()) {
            report(leader);
        }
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
                if (stuck) {
                    judge(leader, Restore.Cause.LISTENER_LOST);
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
        if (!step.reportLost()) {
            report(room);
        }
    }

    private void press(EveningRoom room, Address target, String answer) {
        tell(room, new RoomEvent.Press(true, answer.equals("ANSWERED")));
        room.notBefore = 0;
        room.sent(By.PRESS, target, t);
        if (answer.equals("TIMES_OUT")) {
            room.landing = target;
            tell(room, new RoomEvent.Answered(Restore.Delivery.UNSURE, false));
            return;
        }
        room.drop(Restore.Ended.BY_SPEAKER);
        room.address = target;
        room.opening = false;
        room.doing = answer.equals("ANSWERED") ? TRANSITIONING : STOPPED;
        tell(room, new RoomEvent.Answered(answer.equals("ANSWERED") ? Restore.Delivery.ANSWERED
            : Restore.Delivery.UNSURE, false));
        report(room);
    }

    private void move(EveningRoom room, String answer) {
        room.sent(By.MOVE, Address.RADIO_RELAY, t);
        if (answer.equals("TIMES_OUT")) {
            room.landing = Address.RADIO_RELAY;
            tell(room, new RoomEvent.Answered(Restore.Delivery.UNSURE, false));
            return;
        }
        room.address = Address.RADIO_RELAY;
        room.doing = TRANSITIONING;
        tell(room, new RoomEvent.Answered(Restore.Delivery.ANSWERED, false));
        report(room);
    }

    private void back(EveningRoom room, String[] words) {
        room.reachable = true;
        room.doing = Restore.Doing.valueOf(words[0]);
        if (words.length > 1) {
            room.address = Address.valueOf(words[1]);
        }
        // As a real speaker does: it says it plays, and only then fetches.
        report(room);
        if (room.doing == PLAYING) {
            room.connect(alive, t);
        }
    }

    private void newRun(EveningRoom room) {
        room.facts = RoomFacts.fresh();
        room.listener = false;
        report(room);
        if (room.address == Address.RADIO_RELAY && (room.doing == PLAYING || room.doing == TRANSITIONING)) {
            judge(room, Restore.Cause.LEFT_OVER);
        }
    }

    private void leave(EveningRoom leaver, String[] words) {
        boolean late = words.length > 2 && words[2].equals("LATE");
        List<EveningRoom> rest = rooms.values().stream()
            .filter(room -> room != leaver && room.leader == leaver.leader).toList();
        EveningRoom next = rest.getFirst();
        next.address = leaver.address;
        next.doing = leaver.doing;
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
        Runnable told = () -> {
            tell(leaver, new RoomEvent.Regrouped(stays));
            tell(next, new RoomEvent.Regrouped(true));
        };
        if (late) {
            later.put(t + 1, told);
        } else {
            told.run();
        }
        report(leaver);
        report(next);
    }

    /** What happens with no one's doing. */
    private void world() {
        rooms.values().forEach(room -> {
            if (room.lingerUntil != null && t >= room.lingerUntil) {
                room.lingerUntil = null;
                room.drop(Restore.Ended.STUCK);
            }
            if (room.opening && room.reachable && alive && !room.refuses && t - room.openFrom >= slow) {
                room.opening = false;
                if (!EveningRoom.relay(room.address) || !room.cantReach) {
                    room.connect(alive, t);
                    room.doing = PLAYING;
                    report(room);
                }
            }
            if (room.listener && alive) {
                room.lastAudio = t;
            }
            if (!closed && room.leader == room.number) {
                watch(room);
            }
        });
    }

    /** What the service's tick judges of a room on the relay. */
    private void watch(EveningRoom room) {
        boolean relayed = room.reachable && EveningRoom.relay(room.address);
        if (relayed && !alive && !judged && t - diedAt >= STATION_FAILS_AFTER
                && (room.said == PLAYING || room.said == TRANSITIONING)) {
            judged = true;
            judge(room, Restore.Cause.STATION_FAILED);
        }
        if (!relayed || room.listener || room.said != PLAYING) {
            room.deafSince = null;
        } else if (room.deafSince == null) {
            room.deafSince = t;
        } else if (t - room.deafSince == DEAF_AFTER) {
            judge(room, Restore.Cause.LISTENER_LOST);
        }
    }

    private Sound sound(EveningRoom leader) {
        if (!leader.reachable || leader.doing != PLAYING) {
            return Sound.SILENT;
        }
        return switch (leader.address) {
            case ALBUM -> Sound.ALBUM;
            case LINE_IN -> Sound.LINE_IN;
            case TV -> Sound.TV;
            case OTHER_DIRECT -> Sound.OTHER_STATION;
            case EMPTY -> Sound.SILENT;
            case RADIO_DIRECT -> alive || t - diedAt < BUFFER ? Sound.RADIO : Sound.SILENT;
            case RADIO_RELAY -> t - leader.lastAudio < BUFFER ? Sound.RADIO : Sound.SILENT;
            case SECOND_DIRECT -> alive || t - diedAt < BUFFER ? Sound.SECOND_STATION : Sound.SILENT;
            case SECOND_RELAY -> t - leader.lastAudio < BUFFER ? Sound.SECOND_STATION : Sound.SILENT;
        };
    }
}
