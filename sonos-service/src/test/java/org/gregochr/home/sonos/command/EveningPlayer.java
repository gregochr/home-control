package org.gregochr.home.sonos.command;

import static org.gregochr.home.sonos.command.Restore.Doing.PAUSED;
import static org.gregochr.home.sonos.command.Restore.Doing.PLAYING;
import static org.gregochr.home.sonos.command.Restore.Doing.STOPPED;
import static org.gregochr.home.sonos.command.Restore.Doing.TRANSITIONING;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;
import java.util.function.Supplier;

import org.gregochr.home.sonos.command.EveningBrain.By;
import org.gregochr.home.sonos.command.EveningBrain.Outcome;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Step;

/** Plays an evening, second by second, against an {@link EveningBrain}: the world, and a shell that only does I/O. */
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

    private static final class Room {
        private final int number;
        private int leader;
        private Address address;
        private Restore.Doing doing;
        private boolean reachable = true;
        private boolean listener;
        private long connectedAt = -HOUR;
        private long lastAudio = -HOUR;
        private boolean cantReach;
        private boolean opening;
        private long openFrom;
        private boolean refuses;
        private boolean sendFails;
        private boolean sendTimesOut;
        private Address landing;
        private Restore.Ended ending = Restore.Ended.NONE;
        private Long deafSince;
        private Restore.Doing said;
        private long waitUntil;
        private EveningBrain brain;

        private Room(int number) {
            this.number = number;
        }
    }

    private final Evening evening;
    private final Supplier<EveningBrain> brains;
    private final Map<Integer, Room> rooms = new TreeMap<>();
    private final List<Step> between = new ArrayList<>();
    private long t;
    private boolean alive = true;
    private long diedAt;
    private int slow = OPENS_IN;
    private boolean judged;
    private boolean closing;
    private boolean closed;
    private int restores;

    EveningPlayer(Evening evening, Supplier<EveningBrain> brains) {
        this.evening = evening;
        this.brains = brains;
    }

    Result play() {
        evening.start().forEach(this::begin);
        for (t = 0; t <= evening.endSecond(); t++) {
            evening.steps().stream().filter(step -> step.second() == t).forEach(step -> {
                if (step.anchor() == Anchor.BETWEEN_READ_AND_SEND) {
                    between.add(step);
                } else {
                    step(step);
                }
            });
            if (closing && !closed) {
                shutdown();
            }
            world();
            if (!closed) {
                rooms.values().stream().filter(room -> room.leader == room.number).forEach(this::tick);
            }
        }
        t = evening.endSecond();
        Map<Integer, Sound> heard = new TreeMap<>();
        rooms.values().forEach(room -> heard.put(room.number, sound(rooms.get(room.leader), room)));
        return new Result(heard, restores);
    }

    private static long at(long second) {
        return Duration.ofSeconds(second).toNanos();
    }

    private long now() {
        return at(t);
    }

    private void begin(Evening.Start start) {
        Room room = new Room(start.room());
        room.leader = start.leader();
        room.address = start.address();
        room.doing = Restore.Doing.valueOf(start.state().name());
        room.brain = brains.get();
        rooms.put(room.number, room);
        if (room.address == Address.RADIO_RELAY && room.doing == PLAYING) {
            room.listener = true;
        }
        if (room.leader == room.number && room.doing != STOPPED) {
            // Heard an hour ago, so that every "since" has a before.
            room.said = room.doing;
            room.brain.report(room.address.name(), room.doing, heard(room), at(-HOUR));
        }
    }

    private Restore.Evidence heard(Room room) {
        long from = room.brain.from();
        return new Restore.Evidence(room.listener && at(room.connectedAt) >= from, at(room.lastAudio) >= from,
            room.listener, room.ending);
    }

    private void report(Room room) {
        if (room.reachable) {
            room.said = room.doing;
            room.brain.report(room.address.name(), room.doing, heard(room), now());
        }
    }

    private void connect(Room room) {
        if (!room.cantReach && room.address == Address.RADIO_RELAY) {
            room.listener = true;
            room.connectedAt = t;
            room.lastAudio = alive ? t : room.lastAudio;
        }
    }

    private void drop(Room room, Restore.Ended ending) {
        if (room.listener) {
            room.listener = false;
            room.ending = ending;
        }
    }

    /** A speaker told to play what it holds. */
    private void startPlaying(Room room) {
        boolean radio = room.address == Address.RADIO_RELAY || room.address == Address.RADIO_DIRECT;
        boolean opens = !radio || alive && slow <= OPENS_IN && !room.refuses;
        if (room.address == Address.RADIO_RELAY) {
            opens &= !room.cantReach;
        }
        if (opens) {
            connect(room);
            room.doing = PLAYING;
        } else {
            // It tried and could not: it does not try again of itself.
            room.doing = TRANSITIONING;
            room.opening = false;
        }
        report(room);
    }

    private void trace(Room room, String what) {
        if (Boolean.getBoolean("evening.trace")) {
            System.out.println(evening.id() + " " + t + " room " + room.number + " " + what);
        }
    }

    private void step(Step step) {
        trace(rooms.get(step.room()), step.what() + " " + step.arg() + (step.reportLost() ? " (lost)" : ""));
        Room room = rooms.get(step.room());
        Room leader = rooms.get(room.leader);
        String[] words = step.arg().split(" ");
        switch (step.what()) {
            case PLAY_FAVOURITE -> press(leader, words[0].equals("RADIO") ? Address.RADIO_RELAY : Address.RADIO_DIRECT,
                words[1]);
            case MOVE -> move(leader, words[0]);
            case SPEAKER_CONNECTS -> connect(leader);
            case MUSIC_HEARD -> {
                connect(leader);
                leader.doing = PLAYING;
                leader.opening = false;
                report(leader);
            }
            case AUDIO_ONCE -> {
                leader.lastAudio = t;
                drop(leader, Restore.Ended.STATION);
            }
            case CANT_REACH_RELAY -> {
                leader.cantReach = true;
                drop(leader, Restore.Ended.STUCK);
            }
            case GIVES_UP -> {
                drop(leader, Restore.Ended.BY_SPEAKER);
                become(leader, STOPPED, step);
            }
            case DECK_PAUSE -> {
                boolean reaches = words[0].equals("REACHES");
                leader.brain.press(false, reaches, now());
                if (reaches) {
                    become(leader, PAUSED, step);
                }
            }
            case DECK_PLAY -> {
                boolean reaches = words[0].equals("REACHES");
                leader.brain.press(true, reaches, now());
                if (reaches) {
                    leader.brain.plainPlay(leader.address.name(), now());
                    if (leader.doing != PLAYING) {
                        startPlaying(leader);
                    }
                }
            }
            case TOGGLE_QUEUED -> {
                leader.brain.press(false, false, now());
                leader.brain.waiting(true);
            }
            case QUEUED_PLAY_RUNS -> {
                leader.brain.waiting(false);
                leader.brain.press(true, true, now());
                leader.brain.plainPlay(leader.address.name(), now());
                startPlaying(leader);
            }
            case APP_PLAY -> {
                drop(leader, Restore.Ended.BY_SPEAKER);
                leader.address = Address.valueOf(words[0]);
                leader.opening = false;
                leader.doing = PLAYING;
                connect(leader);
                if (!step.reportLost()) {
                    report(leader);
                }
            }
            case APP_PAUSE -> become(leader, PAUSED, step);
            case APP_STOP -> {
                drop(leader, Restore.Ended.BY_SPEAKER);
                become(leader, STOPPED, step);
            }
            case STATION_DIES -> {
                alive = false;
                diedAt = t;
                judged = false;
            }
            case STATION_RECOVERS -> alive = true;
            case STATION_SLOW -> slow = Integer.parseInt(words[0]);
            case STATION_OPENS -> slow = OPENS_IN;
            case AWAY -> {
                leader.brain.offline(leader.address.name(), leader.said, now());
                leader.reachable = false;
                drop(leader, Restore.Ended.STUCK);
            }
            case BACK -> back(leader, words);
            case NEXT_SEND_FAILS -> leader.sendFails = true;
            case NEXT_SEND_TIMES_OUT -> leader.sendTimesOut = true;
            case REFUSES_ADDRESS -> leader.refuses = true;
            case SEND_LANDS -> {
                drop(leader, Restore.Ended.BY_SPEAKER);
                leader.address = leader.landing;
                become(leader, STOPPED, step);
            }
            case LISTENER_LOST -> {
                Restore.Ended ending = words[0].equals("WRITE_STUCK") ? Restore.Ended.STUCK : Restore.Ended.BY_SPEAKER;
                drop(leader, ending);
                if (ending == Restore.Ended.STUCK) {
                    leader.brain.judged(Restore.Cause.LISTENER_LOST, leader.address.name(), leader.doing, now());
                }
            }
            case SHUTDOWN -> closing = true;
            case NEW_RUN -> newRun(leader);
            case JOIN -> room.leader = Integer.parseInt(words[0]);
            case LEAVE_GROUP -> leave(room, words);
        }
    }

    private void become(Room room, Restore.Doing doing, Step step) {
        room.doing = doing;
        room.opening = false;
        if (!step.reportLost()) {
            report(room);
        }
    }

    private void press(Room room, Address target, String answer) {
        room.brain.press(true, answer.equals("ANSWERED"), now());
        room.brain.loadSent(By.PRESS, target.name(), room.address.name(), room.doing == PLAYING, now());
        if (answer.equals("TIMES_OUT")) {
            room.landing = target;
            room.brain.outcome(Outcome.UNSURE, now());
            return;
        }
        drop(room, Restore.Ended.BY_SPEAKER);
        room.address = target;
        room.opening = false;
        room.doing = answer.equals("ANSWERED") ? TRANSITIONING : STOPPED;
        room.brain.outcome(answer.equals("ANSWERED") ? Outcome.ANSWERED : Outcome.UNSURE, now());
        report(room);
    }

    private void move(Room room, String answer) {
        room.brain.loadSent(By.MOVE, Address.RADIO_RELAY.name(), room.address.name(), room.doing == PLAYING, now());
        if (answer.equals("TIMES_OUT")) {
            room.landing = Address.RADIO_RELAY;
            room.brain.outcome(Outcome.UNSURE, now());
            return;
        }
        room.address = Address.RADIO_RELAY;
        room.doing = TRANSITIONING;
        room.brain.outcome(Outcome.ANSWERED, now());
        report(room);
    }

    private void back(Room room, String[] words) {
        room.reachable = true;
        room.doing = Restore.Doing.valueOf(words[0]);
        if (words.length > 1) {
            room.address = Address.valueOf(words[1]);
        }
        if (room.doing == PLAYING) {
            connect(room);
        }
        room.brain.firstWord(now());
        report(room);
    }

    private void newRun(Room room) {
        room.brain = brains.get();
        room.listener = false;
        report(room);
        if (room.address == Address.RADIO_RELAY && (room.doing == PLAYING || room.doing == TRANSITIONING)) {
            room.brain.judged(Restore.Cause.LEFT_OVER, room.address.name(), room.doing, now());
        }
    }

    private void leave(Room leaver, String[] words) {
        List<Room> rest = rooms.values().stream()
            .filter(room -> room != leaver && room.leader == leaver.leader).toList();
        Room next = rest.getFirst();
        next.address = leaver.address;
        next.doing = leaver.doing;
        next.opening = leaver.opening;
        next.openFrom = leaver.openFrom;
        rest.forEach(room -> room.leader = next.number);
        leaver.leader = leaver.number;
        leaver.address = Address.valueOf(words[0]);
        leaver.doing = Restore.Doing.valueOf(words[1]);
        leaver.opening = false;
        report(leaver);
        report(next);
    }

    /** What happens with no one's doing. */
    private void world() {
        rooms.values().forEach(room -> {
            if (room.opening && room.reachable && alive && !room.refuses && t - room.openFrom >= slow) {
                room.opening = false;
                if (room.address != Address.RADIO_RELAY || !room.cantReach) {
                    connect(room);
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
    private void watch(Room room) {
        boolean relayed = room.reachable && room.address == Address.RADIO_RELAY;
        if (relayed && !alive && !judged && t - diedAt >= STATION_FAILS_AFTER
                && (room.said == PLAYING || room.said == TRANSITIONING)) {
            judged = true;
            room.brain.judged(Restore.Cause.STATION_FAILED, room.address.name(), room.doing, now());
        }
        if (!relayed || room.listener || room.said != PLAYING) {
            room.deafSince = null;
        } else if (room.deafSince == null) {
            room.deafSince = t;
        } else if (t - room.deafSince == DEAF_AFTER) {
            room.brain.judged(Restore.Cause.LISTENER_LOST, room.address.name(), room.doing, now());
        }
    }

    private void tick(Room room) {
        boolean woken = room.brain.woken();
        if (!room.brain.owes() || !woken && !closing && now() - room.waitUntil < 0) {
            return;
        }
        String address = room.reachable ? room.address.name() : null;
        Restore.Doing doing = room.doing;
        Restore.Decision decision = room.brain.decide(address, doing, heard(room), now());
        if (decision instanceof Restore.Send && !between.isEmpty()) {
            List<Step> due = List.copyOf(between);
            between.clear();
            due.forEach(this::step);
            decision = room.brain.decide(address, doing, heard(room), now());
        }
        trace(room, address + " " + doing + " -> " + decision);
        room.brain.apply(decision, now());
        room.waitUntil = decision instanceof Restore.Wait wait ? wait.until() : now();
        if (decision instanceof Restore.Send) {
            send(room);
        }
    }

    private void send(Room room) {
        restores++;
        room.brain.loadSent(By.RESTORE, Address.RADIO_DIRECT.name(), room.address.name(), room.doing == PLAYING,
            now());
        if (room.refuses || room.sendFails) {
            room.sendFails = false;
            room.brain.outcome(Outcome.NEVER, now());
        } else if (room.sendTimesOut) {
            room.sendTimesOut = false;
            room.brain.outcome(Outcome.UNSURE, now());
        } else {
            drop(room, Restore.Ended.BY_SPEAKER);
            room.address = Address.RADIO_DIRECT;
            room.doing = TRANSITIONING;
            room.opening = true;
            room.openFrom = t;
            room.brain.outcome(Outcome.ANSWERED, now());
            report(room);
        }
    }

    private void shutdown() {
        rooms.values().stream().filter(room -> room.leader == room.number).forEach(room -> {
            room.brain.closing(now());
            tick(room);
            // A quiet swap, or nothing: the relay's address dies with the service.
            if (room.address == Address.RADIO_RELAY && room.reachable) {
                room.address = Address.RADIO_DIRECT;
                room.doing = STOPPED;
            }
        });
        rooms.values().forEach(room -> room.listener = false);
        closed = true;
    }

    private Sound sound(Room leader, Room room) {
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
        };
    }
}
