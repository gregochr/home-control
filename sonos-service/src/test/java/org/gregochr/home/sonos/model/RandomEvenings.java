package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.HashMap;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.PriorityQueue;
import java.util.Random;
import java.util.Set;
import java.util.stream.Collectors;
import java.util.stream.IntStream;

import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.evening.Evening;
import org.gregochr.home.sonos.evening.Evening.Address;
import org.gregochr.home.sonos.evening.Evening.Anchor;
import org.gregochr.home.sonos.evening.Evening.Sound;
import org.gregochr.home.sonos.evening.Evening.Start;
import org.gregochr.home.sonos.evening.Evening.State;
import org.gregochr.home.sonos.evening.Evening.Step;
import org.gregochr.home.sonos.evening.Evening.What;

/**
 * An evening drawn as it goes, from a seed: each step is chosen from what the household then holds, so that it is one a
 * person, a speaker or the network could make. The steps drawn are kept, and can be played again.
 */
final class RandomEvenings implements EveningPlayer.Script {

    private static final int[] GAPS = {1, 2, 3, 5, 8, 12, 20, 30, 45, 90, 200, 400, 700};
    /** Seconds after the last step before what is heard is left alone. */
    private static final int AFTER = 700;
    static final int QUIET = 700;

    /** A step that follows another, at its second. */
    private record Later(int second, long order, int room, What what, String arg) {
    }

    private final World world;
    final int rooms;
    final int horizon;
    private final PriorityQueue<Later> laters = new PriorityQueue<>(
        (a, b) -> a.second() != b.second() ? Integer.compare(a.second(), b.second())
            : Long.compare(a.order(), b.order()));
    private final List<Step> given = new ArrayList<>();
    private long orders;
    private int next;
    private boolean shut;
    private boolean sent;
    private final Map<Integer, Boolean> waiting = new HashMap<>();
    private final Evening evening;
    private final Set<Integer> onOwnAddress = new HashSet<>();
    boolean stopsOften;
    private boolean stopped;
    int quietRoom;

    RandomEvenings(long seed) {
        this.world = new World(seed, 3);
        this.rooms = 1 + Math.min(draw("rooms").nextInt(4), 2);
        this.horizon = 120 + draw("length").nextInt(1_800);
        this.next = 1 + draw("gap").nextInt(10);
        this.quietRoom = chance("quiet spell", 5) ? 1 + draw("quiet spell").nextInt(rooms) : 0;
        this.evening = starting();
        if (quietRoom > 0) {
            Scenes.quietSpell(this);
        }
    }

    /**
     * A load that opens the station's own address: about 1 in 100 stops by itself, as a real station might (assumed).
     */
    private void stations(int second, Stage stage) {
        for (int room = 1; room <= rooms; room++) {
            Speaker speaker = stage.speaker(room);
            boolean opened = speaker.moving() && Stage.direct(speaker.uri) && Stage.ours(speaker.uri);
            if (!opened) {
                onOwnAddress.remove(room);
            } else if (onOwnAddress.add(room)) {
                boolean first = stopsOften && !stopped;
                if (first || chance("gives up", stopsOften ? 30 : 1)) {
                    stopped = true;
                    later(second + 2 + draw("gives up").nextInt(20), room, What.GIVES_UP, "");
                }
            }
        }
    }

    Random draw(String purpose) {
        return world.draws("evening " + purpose);
    }

    private boolean chance(String purpose, int percent) {
        return draw(purpose).nextInt(100) < percent;
    }

    /** The evening this script is played on: where its rooms begin and when it ends. */
    Evening evening() {
        return evening;
    }

    private Evening starting() {
        List<Start> start = new ArrayList<>();
        for (int room = 1; room <= rooms; room++) {
            int leader = room > 1 && chance("grouped", 25) ? 1 : room;
            int roll = draw("start").nextInt(100);
            Address address = roll < 50 ? Address.RADIO_RELAY : roll < 65 ? Address.RADIO_DIRECT : Address.ALBUM;
            State state = roll < 65 || roll >= 85 ? State.PLAYING : State.STOPPED;
            start.add(room == quietRoom ? new Start(room, Address.RADIO_RELAY, State.PLAYING, room)
                : new Start(room, address, state, leader));
        }
        Map<Integer, Sound> heard = IntStream.rangeClosed(1, rooms).boxed()
            .collect(Collectors.toMap(room -> room, room -> Sound.SILENT));
        return new Evening("random", "random", start, List.of(), horizon + AFTER, heard, Evening.ANY);
    }

    List<Step> given() {
        return given;
    }

    @Override
    public List<Step> at(int second, Stage stage) {
        List<Step> now = new ArrayList<>();
        stations(second, stage);
        while (!laters.isEmpty() && laters.peek().second() <= second) {
            Later later = laters.poll();
            follow(later, stage, second).ifPresent(now::add);
        }
        if (second == next && second < horizon) {
            for (int attempt = 0; attempt < 8; attempt++) {
                Step step = draw(second, stage);
                if (step != null) {
                    now.add(step);
                    break;
                }
            }
            next = second + GAPS[draw("gap").nextInt(GAPS.length)];
        }
        given.addAll(now);
        return now;
    }

    void later(int second, int room, What what, String arg) {
        laters.add(new Later(second, orders++, room, what, arg));
    }

    private static Step step(int second, int room, What what, String arg, boolean lost) {
        return new Step(second, room, what, arg, lost, Anchor.AT_SECOND);
    }

    private boolean lost() {
        return chance("report lost", 12);
    }

    private static int head(Stage stage, int room) {
        return stage.household.groups.head(room).number;
    }

    /** A step that follows one drawn before, if it still can happen. */
    private Optional<Step> follow(Later later, Stage stage, int second) {
        if (later.what() == What.MUSIC_HEARD && stage.slow > 0 && second < horizon) {
            // A slow station is heard late, not never: asked again when it might have opened.
            later(second + Math.min(stage.slow, 30), later.room(), What.MUSIC_HEARD, "");
            return Optional.empty();
        }
        Speaker speaker = stage.speaker(later.room());
        if (!possible(later, stage, speaker)) {
            return Optional.empty();
        }
        String arg = later.what() == What.BACK && later.arg().isEmpty() ? backAs(speaker) : later.arg();
        boolean unheard = later.what() == What.GIVES_UP && (!speaker.reachable || lost());
        happens(later);
        return Optional.of(step(second, later.room(), later.what(), arg, unheard));
    }

    private boolean possible(Later later, Stage stage, Speaker speaker) {
        return switch (later.what()) {
            case SPEAKER_CONNECTS, MUSIC_HEARD -> relayFollows(later, stage, speaker);
            case BACK -> !speaker.reachable;
            case STATION_RECOVERS -> !stage.stationAlive;
            case STATION_OPENS -> stage.slow > 0;
            case PLAY_FAVOURITE, AWAY -> head(stage, later.room()) == later.room() && speaker.reachable && !shut;
            case GIVES_UP -> head(stage, later.room()) == later.room() && speaker.moving()
                && Stage.direct(speaker.uri);
            default -> stillOwn(later, stage, speaker);
        };
    }

    /** A speaker on a relay address connects, or is heard once the station opens. */
    private static boolean relayFollows(Later later, Stage stage, Speaker speaker) {
        if (!awaited(later.room(), stage, speaker)) {
            return false;
        }
        return later.what() == What.SPEAKER_CONNECTS ? speaker.station == null && !stage.relayUnreachable
            : speaker.station != null && stage.stationAlive && stage.slow == 0;
    }

    /** A speaker that leads, can be reached and is moving on a relay address. */
    private static boolean awaited(int room, Stage stage, Speaker speaker) {
        return head(stage, room) == room && speaker.reachable && speaker.onRelay() && speaker.moving();
    }

    /** What hangs on what this script itself left open. */
    private boolean stillOwn(Later later, Stage stage, Speaker speaker) {
        return switch (later.what()) {
            case SEND_LANDS -> head(stage, later.room()) == later.room() && speaker.reachable
                && stage.extra(later.room()).inFlight != null;
            case SEND_NEVER_ARRIVED -> sent;
            case QUEUED_PLAY_RUNS, QUEUED_PAUSE_RUNS -> waiting.getOrDefault(later.room(), false);
            case NEW_RUN -> shut;
            // Only of a leader that went for good: one still out of reach, and still leading others.
            case LEAVE_GROUP -> !speaker.reachable && head(stage, later.room()) == later.room()
                && stage.household.groups.of(later.room()).size() > 1;
            default -> true;
        };
    }

    private void happens(Later later) {
        switch (later.what()) {
            case NEW_RUN -> {
                shut = false;
                waiting.clear();
            }
            case QUEUED_PLAY_RUNS, QUEUED_PAUSE_RUNS -> waiting.put(later.room(), false);
            case SEND_NEVER_ARRIVED -> sent = false;
            default -> {
            }
        }
    }

    /** What a speaker says as it comes back: what a person made of it, else one of what it might. */
    private String backAs(Speaker speaker) {
        if (speaker.state == TransportState.STOPPED || speaker.state == TransportState.PAUSED) {
            return speaker.state.name();
        }
        int roll = draw("back").nextInt(100);
        return roll < 50 ? "STOPPED" : roll < 85 ? "PLAYING" : "TRANSITIONING";
    }

    /** One step drawn from what there is, or null if the one drawn cannot happen. */
    private Step draw(int second, Stage stage) {
        int number = head(stage, 1 + draw("room").nextInt(rooms));
        Speaker speaker = stage.speaker(number);
        if (number == quietRoom && second <= QUIET + 60) {
            return null;
        }
        int kind = draw("kind").nextInt(100);
        if (kind < 16) {
            return favourite(second, speaker);
        } else if (kind < 36) {
            return deck(second, speaker, kind);
        } else if (kind < 55) {
            return app(second, speaker, kind);
        } else if (kind < 70) {
            return station(second, stage, speaker, kind);
        } else if (kind < 84) {
            return network(second, stage, speaker, kind);
        } else if (kind < 90) {
            return sends(second, number, kind);
        } else if (kind < 96) {
            return grouping(second, stage, speaker);
        }
        return run(second, kind);
    }

    private Step favourite(int second, Speaker speaker) {
        if (!speaker.reachable || shut) {
            return null;
        }
        int what = draw("favourite").nextInt(100);
        String which = what < 70 ? "RADIO" : what < 85 ? "RADIO_DIRECTLY" : "SECOND";
        String ends = drawEnding();
        if (ends.equals("SENT") && sent) {
            return null;
        }
        ending(second, speaker.number, which, ends);
        return step(second, speaker.number, What.PLAY_FAVOURITE, which + " " + ends, false);
    }

    private String drawEnding() {
        int how = draw("favourite").nextInt(100);
        return how < 78 ? "ANSWERED" : how < 90 ? "TIMES_OUT" : how < 95 ? "TIMES_OUT_STOPPED" : "SENT";
    }

    /** What follows from the way the favourite's call ends. */
    private void ending(int second, int number, String which, String ends) {
        if (ends.equals("SENT")) {
            sent = true;
            later(second + 5 + draw("favourite").nextInt(20), number, What.SEND_NEVER_ARRIVED, "");
        } else if (ends.equals("TIMES_OUT") && chance("lands", 60)) {
            later(second + landsAfter(), number, What.SEND_LANDS, "");
        } else if (ends.equals("ANSWERED") && !which.equals("RADIO_DIRECTLY")) {
            relayed(second, number);
        }
    }

    /** Section 11: nine in ten within 15 s, one in a hundred after 2 minutes. */
    int landsAfter() {
        int late = draw("lands").nextInt(100);
        if (late < 90) {
            return 3 + draw("lands").nextInt(13);
        }
        return late < 99 ? 15 + draw("lands").nextInt(105) : 120 + draw("lands").nextInt(540);
    }

    /** A speaker given a relay address connects and is heard, late, or never. */
    void relayed(int second, int number) {
        int how = draw("connects").nextInt(100);
        if (how < 88) {
            int after = how < 78 ? 2 : 8;
            later(second + after, number, What.SPEAKER_CONNECTS, "");
            later(second + after + 1, number, What.MUSIC_HEARD, "");
        }
    }

    private Step deck(int second, Speaker speaker, int kind) {
        if (shut) {
            return null;
        }
        int number = speaker.number;
        String reach = draw("reach").nextInt(100) < 80 && speaker.reachable ? "REACHES" : "NEVER_REACHES";
        if (kind < 25) {
            String arg = reach.equals("REACHES") && chance("reach", 30) ? "REACHES_STOPPED" : reach;
            return step(second, number, What.DECK_PAUSE, arg, speaker.reachable && lost());
        }
        if (kind < 32) {
            String arg = reach.equals("REACHES") && chance("reach", 12) ? "TIMES_OUT" : reach;
            return step(second, number, What.DECK_PLAY, arg, false);
        }
        return waits(second, speaker, kind);
    }

    /** A press that waits behind a call, or a play of an album that never reaches. */
    private Step waits(int second, Speaker speaker, int kind) {
        int number = speaker.number;
        if (kind < 34 && speaker.moving() && !waiting.getOrDefault(number, false)) {
            waiting.put(number, true);
            later(second + 1 + draw("queued").nextInt(20), number, What.QUEUED_PLAY_RUNS, "");
            return step(second, number, What.TOGGLE_QUEUED, "PLAYING", false);
        }
        if (kind < 35 && !waiting.getOrDefault(number, false)) {
            waiting.put(number, true);
            later(second + 1 + draw("queued").nextInt(20), number, What.QUEUED_PAUSE_RUNS,
                chance("queued", 30) ? "REACHES_STOPPED" : "REACHES");
            return step(second, number, What.PAUSE_QUEUED, "", false);
        }
        return kind == 35 && chance("album", 50)
            ? step(second, number, What.DECK_ALBUM_NEVER_REACHES, "", false) : null;
    }

    /** What a person does at a speaker or in the Sonos app. */
    private Step app(int second, Speaker speaker, int kind) {
        boolean lost = !speaker.reachable || lost();
        if (kind < 46) {
            return stops(second, speaker, kind < 43 ? What.APP_STOP : What.APP_PAUSE, lost);
        }
        if (!speaker.reachable) {
            return null;
        }
        int choice = draw("app").nextInt(100);
        Address address = choice < 45 ? Address.RADIO_DIRECT : choice < 60 ? Address.OTHER_DIRECT
            : choice < 80 ? Address.ALBUM : choice < 90 ? Address.LINE_IN : Address.TV;
        if (speaker.moving() && speaker.uri.equals(Stage.uri(address))) {
            return null;
        }
        return step(second, speaker.number, What.APP_PLAY, address.name(), false);
    }

    /** A stop of what is moving or paused; a pause of what is moving. */
    private Step stops(int second, Speaker speaker, What what, boolean lost) {
        boolean something = speaker.moving()
            || what == What.APP_STOP && speaker.state == TransportState.PAUSED;
        return something ? step(second, speaker.number, what, "", lost) : null;
    }

    private Step station(int second, Stage stage, Speaker speaker, int kind) {
        int number = speaker.number;
        if (kind < 60) {
            return dies(second, stage, number);
        }
        if (kind < 63) {
            return slow(second, stage, number);
        }
        if (kind < 67) {
            return null;
        }
        if (speaker.reachable && speaker.onRelay() && speaker.station != null) {
            return step(second, number, What.LISTENER_LOST, chance("lost", 50) ? "WRITE_STUCK" : "CLIENT_CLOSED",
                false);
        }
        return null;
    }

    private Step dies(int second, Stage stage, int number) {
        if (!stage.stationAlive) {
            return null;
        }
        if (chance("station", 75)) {
            later(second + 5 + draw("station").nextInt(300), number, What.STATION_RECOVERS, "");
        }
        return step(second, number, What.STATION_DIES, "", false);
    }

    private Step slow(int second, Stage stage, int number) {
        if (stage.slow > 0) {
            return step(second, number, What.STATION_OPENS, "", false);
        }
        later(second + 20 + draw("station").nextInt(500), number, What.STATION_OPENS, "");
        return step(second, number, What.STATION_SLOW, chance("station", 40) ? "999"
            : Integer.toString(8 + draw("station").nextInt(30)), false);
    }

    private Step network(int second, Stage stage, Speaker speaker, int kind) {
        int number = speaker.number;
        if (kind < 80) {
            return away(second, speaker, stage.household.groups.of(number).size() > 1);
        }
        if (kind < 83 && speaker.reachable && !shut && stage.sound(number) != Sound.SILENT
                && speaker.uri.equals(Household.FAVOURITE_URI)) {
            return move(second, number);
        }
        return kind == 83 && chance("relay unreachable", 30)
            ? step(second, number, What.CANT_REACH_RELAY, "", false) : null;
    }

    private Step away(int second, Speaker speaker, boolean leads) {
        if (!speaker.reachable || shut) {
            return null;
        }
        int spell = draw("away").nextInt(100);
        if (leads && chance("gone for good", 25)) {
            // Section 4: a leader that never comes back; the group goes on without it.
            later(second + 5 + draw("gone for good").nextInt(40), speaker.number, What.LEAVE_GROUP,
                "EMPTY STOPPED REST_STOPPED");
        } else {
            later(second + (spell < 70 ? 5 + draw("away").nextInt(195) : 200 + draw("away").nextInt(600)),
                speaker.number, What.BACK, "");
        }
        return step(second, speaker.number, What.AWAY,
            chance("away", 30) ? "LINGERS " + draw("away").nextInt(40) : "", false);
    }

    private Step move(int second, int number) {
        boolean answered = chance("move", 80);
        if (answered) {
            relayed(second, number);
        } else if (chance("lands", 60)) {
            later(second + 3 + draw("lands").nextInt(60), number, What.SEND_LANDS, "");
        }
        return step(second, number, What.MOVE, answered ? "ANSWERED" : "TIMES_OUT", false);
    }

    private Step sends(int second, int number, int kind) {
        if (kind < 87) {
            return step(second, number, What.NEXT_SEND_FAILS, "", false);
        }
        if (kind < 89) {
            return step(second, number, What.NEXT_SEND_TIMES_OUT, "", false);
        }
        return chance("refuses", 30) ? step(second, number,
            chance("refuses", 50) ? What.REFUSES_ADDRESS : What.SENDS_TIME_OUT_TAKEN, "", false) : null;
    }

    private Step grouping(int second, Stage stage, Speaker speaker) {
        int number = speaker.number;
        List<Integer> group = stage.household.groups.of(number);
        if (!speaker.reachable || shut || rooms == 1) {
            return null;
        }
        if (group.size() > 1 && chance("grouping", 60)) {
            int leaver = group.get(draw("grouping").nextInt(group.size()));
            if (!stage.speaker(leaver).reachable) {
                return null;
            }
            int how = draw("grouping").nextInt(100);
            String shows = how < 35 ? "OTHER_DIRECT PLAYING" : how < 70 ? "RADIO_RELAY STOPPED" : "ALBUM STOPPED";
            return step(second, leaver, What.LEAVE_GROUP, shows, false);
        }
        int other = head(stage, 1 + draw("grouping").nextInt(rooms));
        if (group.size() > 1 || other == number || !stage.speaker(other).reachable) {
            return null;
        }
        return step(second, number, What.JOIN, Integer.toString(other), false);
    }

    /** A release, or a crash and a new run. */
    private Step run(int second, int kind) {
        if (shut || !chance("run", 50)) {
            return null;
        }
        if (kind < 98) {
            shut = true;
            later(second + 3 + draw("run").nextInt(60), 1, What.NEW_RUN, "");
            return step(second, 1, What.SHUTDOWN, "", false);
        }
        waiting.clear();
        return step(second, 1, What.NEW_RUN, "", false);
    }
}
