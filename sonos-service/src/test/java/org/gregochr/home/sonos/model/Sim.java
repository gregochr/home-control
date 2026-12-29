package org.gregochr.home.sonos.model;

import java.time.Duration;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.sonos.command.TransportSpec;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouriteType;
import org.gregochr.home.sonos.device.TransportState;
import tools.jackson.databind.json.JsonMapper;
import tools.jackson.databind.node.ObjectNode;

/** Plays one scenario against the real service and judges it. */
final class Sim {

    private static final String ALIAS = "radio_one";
    private static final String OTHER_ALIAS = "radio_two";
    private static final String ITEM = "apple-track";

    private final World world;
    private final Household household;
    private final ModelTransport transport;
    private final List<Favourite> favourites = List.of(
        new Favourite("FV:2/1", "Radio One", FavouriteType.INSTANT_PLAY, Household.FAVOURITE_URI, "<DIDL/>",
            "object.item.audioItem.audioBroadcast"),
        new Favourite("FV:2/2", "Radio Two", FavouriteType.INSTANT_PLAY, Household.OTHER_URI, "<DIDL/>",
            "object.item.audioItem.audioBroadcast"));
    private final List<Press> presses = new ArrayList<>();
    private Service service;

    private record Press(CommandId id, List<Integer> group, boolean music, boolean toggle, long at) {
    }

    /** When the run of the service now answering began. */
    private long runStarted = Long.MIN_VALUE / 2;

    private Sim(Scenario scenario) {
        this.world = new World(scenario.seed(), scenario.rooms());
        this.household = new Household(world);
        this.transport = new ModelTransport(household, favourites);
        transport.sent = this::sent;
    }

    /** Runs the scenario; the world that comes back holds what was broken and the timeline. */
    static World run(Scenario scenario) {
        Sim sim = new Sim(scenario);
        try {
            sim.play(scenario);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
        } catch (RuntimeException | AssertionError e) {
            sim.world.violated("CRASH: " + e);
        }
        return sim.world;
    }

    private void play(Scenario scenario) throws InterruptedException {
        service = new Service(household, transport, favourites);
        pass(Duration.ofSeconds(2));
        for (Scenario.Event event : scenario.events()) {
            if (event.gap() < 0) {
                transport.anchored.add(new ModelTransport.Anchored(-event.gap() - 1, () -> inOurLoad(event, scenario)));
            } else {
                pass(Duration.ofMillis(event.gap()));
                act(event, scenario);
            }
        }
        settle();
    }

    private void act(Scenario.Event event, Scenario scenario) throws InterruptedException {
        if (event.gap() >= 3_600_000) {
            world.reach("hours of quiet");
        }
        if (event.kind() == Scenario.Kind.DECK_FAVOURITE && event.value() % 4 == 1) {
            world.reach("two stations");
        }
        world.log("== " + event.kind() + " room " + event.room() + " (" + event.value() + ")");
        apply(event, scenario.rooms());
        service.pump();
    }

    /** Only what a person or the network does can fall inside a load; see {@link Scenario}. */
    private void inOurLoad(Scenario.Event event, Scenario scenario) {
        try {
            act(event, scenario);
        } catch (InterruptedException e) {
            throw new IllegalStateException(e);
        }
    }

    /** Lets the world go quiet, then judges what is owed. */
    private void settle() {
        world.quiet = true;
        world.speakers.forEach(speaker -> speaker.armed = Speaker.Hollow.NONE);
        world.losingUntil = world.now();
        java.util.Arrays.fill(transport.faults, ModelTransport.Fault.NONE);
        service.stalledUntil = world.now();
        // Every spell away, and every silent station, is over within this.
        pass(Duration.ofSeconds(70));
        pass(Duration.ofSeconds(30));
        judge();
        world.quiet = false;
    }

    private void pass(Duration time) {
        world.run(time, () -> {
            service.pump();
            stillSounding();
        });
    }

    /** Version 3, section 1: sound in a room keeps it alive. */
    private void stillSounding() {
        for (Speaker speaker : world.speakers) {
            if (household.groups.head(speaker.number) == speaker && speaker.audible()
                    && Household.ourStation(speaker.uri)) {
                world.truth.alive(household.groups.of(speaker.number), world.now());
                world.truth.knownMoving(household.groups.of(speaker.number));
            }
        }
    }

    private void judge() {
        for (Speaker speaker : world.speakers) {
            int number = speaker.number;
            if (household.groups.head(number) != speaker) {
                continue;
            }
            Room room = world.truth.room(number);
            judgeAfterQuiet(speaker, room);
            judgeUnmoved(speaker, room);
            // Owed at the moment the world went quiet and still owed now: by sound, whatever the speaker says.
            if (world.truth.owed(number, world.now()) && !speaker.audible()) {
                judgeOwed(speaker, room);
            }
        }
    }

    /**
     * Music wanted on a station that can be relayed, long quiet: it has had its usual move (3.5). Only for a room not
     * moved at all in this run of the service, since the limit of 3 reloads in 15 minutes may hold back a second.
     */
    private void judgeUnmoved(Speaker speaker, Room room) {
        boolean wanted = !room.silenced && room.pressedHere && room.failedMoves == 0;
        if (wanted && speaker.audible() && !speaker.onRelay() && relayable(speaker.uri)
                && speaker.directAt - runStarted > 0 && speaker.relayedAt - runStarted <= 0) {
            world.violated("MOVE: room " + speaker.number + " plays on its direct address and is never moved");
        }
    }

    private void judgeOwed(Speaker speaker, Room room) {
        boolean believed = speaker.hollow && speaker.moving() && !speaker.onRelay();
        // A move is due only of what this run of the service put there.
        boolean notLoadedHere = speaker.directAt - runStarted <= 0;
        if (believed && (notLoadedHere || room.failedMoves >= 2 || !relayable(speaker.uri))) {
            // 3.5: PLAYING on a direct address is believed, and no move of this room is due any more.
            world.truth.ambiguous("silent-on-direct-no-move-due");
        } else if (speaker.leftQuiet()) {
            // 3.5: a hand-back that failed, or a crash, can leave a room quiet until play is pressed.
            world.truth.ambiguous("relay-died-room-left-quiet");
        } else if (room.unseenStart) {
            world.truth.ambiguous(Truth.CROSSING);
        } else if (!room.pressedHere && !room.startHeard) {
            world.truth.ambiguous(Truth.UNHEARD);
        } else {
            world.violated("LIVENESS R4: room " + speaker.number + " is owed its music and is " + speaker.state
                + " " + Household.kind(speaker.uri));
        }
    }

    /**
     * A room silenced is not started by us. The first Play of a load already on its way when a pause was pressed, which
     * then never reached the speaker, is no new start.
     */
    private void judgeAfterQuiet(Speaker speaker, Room room) {
        boolean newStart = speaker.setAt - room.silencedAt > 0 || room.reached;
        if (room.silenced && room.doubt == null && speaker.moving() && speaker.usStartedAt != Long.MIN_VALUE
                && speaker.usStartedAt - room.silencedAt > 0 && newStart) {
            world.violated("R1: after quiet, room " + speaker.number + " plays by our doing, though silenced by "
                + room.silencedBy);
        }
    }

    /**
     * How late a timed-out load lands (version 3, section 11; assumed): 90 in 100 within 15 s, 9 more within 2 min,
     * 1 between 2 and 11 min, so that both sides of the 10 minutes an unanswered address counts are played.
     */
    private static long howLate(int value) {
        if (value < 900) {
            return 3_000 + value * 13L;
        }
        return value < 990 ? 15_000 + (value - 900) * 1_180L : 120_000 + (value - 990) * 60_000L;
    }

    private static boolean relayable(String uri) {
        return uri.equals(Household.FAVOURITE_URI) || uri.equals(Household.OTHER_URI);
    }

    private void apply(Scenario.Event event, int rooms) throws InterruptedException {
        int number = event.room();
        int value = event.value();
        switch (event.kind()) {
            case DECK_FAVOURITE, DECK_PLAY, DECK_PAUSE, DECK_TOGGLE, DECK_NEXT, DECK_PREVIOUS, DECK_ITEM, DECK_STREAM ->
                press(number, event.kind(), value);
            case DECK_GROUP, DECK_UNGROUP, DECK_GROUP_TOGGLE -> grouping(number, event.kind(), 1 + value % rooms);
            case APP_PLAY -> household.appPlay(number);
            case APP_STOP -> household.appStop(number, TransportState.STOPPED);
            case APP_PAUSE -> household.appStop(number, world.pausedState(number));
            case APP_GROUP -> household.groups.join(number, 1 + value % rooms);
            case APP_UNGROUP -> household.groups.leave(value < 500 ? household.groups.head(number).number : number);
            case SETTLE -> settle();
            default -> trouble(event);
        }
    }

    private void trouble(Scenario.Event event) throws InterruptedException {
        int number = event.room();
        int value = event.value();
        switch (event.kind()) {
            case VANISH, UNREACHABLE, STATION_SILENT, FAIL_BEFORE, FAIL_AFTER, FAIL_LATE, STATION_STALE ->
                fails(number, event.kind(), value);
            case APP_SWITCH -> new AppSwitch(household).to(number, value);
            case HOLLOW -> household.goHollow(number, value);
            case SAYS_AGAIN -> household.report(household.groups.head(number));
            case STALL -> service.stalledUntil = world.now() + Duration.ofMillis(1_000 + value * 40L).toNanos();
            case LOSE_REPORTS -> world.losingUntil = world.now() + Duration.ofMillis(2_000 + value * 8L).toNanos();
            case RESTART -> restart(true);
            case CRASH -> restart(false);
            case WALL_STEP -> world.clock.jumpTo(world.clock.instant().plusSeconds(value % 2 == 0 ? 3_600 : -3_600));
            default -> throw new IllegalStateException(event.kind().name());
        }
    }

    /** What goes wrong for one room's speaker or station. */
    private void fails(int number, Scenario.Kind kind, int value) {
        switch (kind) {
            case UNREACHABLE -> {
                household.cutOffSince[number - 1] = world.now();
                household.groups.unreachable(number, 3_000 + value * 60L);
            }
            case VANISH -> household.groups.vanish(number, 3_000 + value * 60L);
            case STATION_SILENT -> silence(number, value);
            case FAIL_BEFORE -> transport.faults[number - 1] = ModelTransport.Fault.BEFORE;
            case FAIL_LATE -> household.late.next(number, howLate(value));
            case STATION_STALE -> service.stationGoesStale(household.groups.head(number).uri);
            default -> transport.faults[number - 1] = ModelTransport.Fault.AFTER;
        }
    }

    private void restart(boolean clean) throws InterruptedException {
        if (clean) {
            // Version 3, section 2: a load with Play that has gone out is owed until heard, also 3 s before a release.
            world.speakers.stream().filter(speaker -> speaker.loading && speaker.usStartedAt != Long.MIN_VALUE)
                .forEach(speaker -> world.truth.ourFailure(household.groups.of(speaker.number), world.now(), false));
            transport.judge.shuttingDown = true;
            service.shutDown();
            transport.judge.shuttingDown = false;
        } else {
            service.crash();
            world.speakers.forEach(speaker -> world.truth.debtLost(speaker.number));
        }
        // The relay is gone with the run that served it: nothing connects to it any more.
        household.served = uri -> null;
        household.relayDied();
        // A pause that never took effect is not known to the new service: 3.5, "stops made before a restart".
        for (Speaker speaker : world.speakers) {
            if (speaker.moving()) {
                household.groups.of(speaker.number).forEach(world.truth::restartForgets);
            }
        }
        world.log("the service " + (clean ? "restarts" : "crashed and starts again"));
        presses.clear();
        pass(Duration.ofSeconds(3));
        for (Speaker speaker : world.speakers) {
            // Version 3: LEFT_OVER is a new run first hearing PLAYING or TRANSITIONING on an address nothing serves.
            if (speaker.onRelay() && speaker.moving()) {
                world.truth.alive(household.groups.of(speaker.number), world.now());
                world.truth.cause(household.groups.of(speaker.number), Room.Cause.LEFT_OVER);
            }
            speaker.leftOver = speaker.onRelay();
            speaker.firstHeard = null;
            speaker.wantedSince = false;
        }
        service = new Service(household, transport, favourites);
        runStarted = world.now();
    }

    private void silence(int number, int value) {
        ModelStation station = household.groups.head(number).station;
        if (station == null) {
            return;
        }
        station.silent(true);
        long since = world.now();
        // The speaker has buffer left (3.5): well over the ten seconds the service allows a station.
        world.in(19_000 + world.draws("station", number).nextInt(6_000), () -> {
            Speaker speaker = household.groups.head(number);
            if (station.silentNow() && speaker.station == station) {
                world.log("speaker " + speaker.number + " runs out of the silent station");
                long cut = household.cutOffSince[speaker.number - 1];
                boolean deaf = !speaker.reachable || service.stalledUntil - since > 0
                    || cut != Long.MIN_VALUE && cut - since > -60_000_000_000L;
                if (deaf) {
                    // The service could not act on the silence: to it the speaker just gave up.
                    world.truth.either(household.groups.of(speaker.number), "speaker-gave-up-by-itself");
                } else {
                    world.truth.ourFailure(household.groups.of(speaker.number), world.now(), true);
                    world.truth.cause(household.groups.of(speaker.number), Room.Cause.STATION_FAILED);
                }
                household.stop(speaker, TransportState.STOPPED);
                household.report(speaker);
            }
        });
        world.in(30_000 + value * 30L, () -> station.silent(false));
    }

    /** Whether the deck shows the room playing: what a press still waiting asks, else what was last reported. */
    private boolean shownPlaying(List<Integer> group) {
        for (int i = presses.size() - 1; i >= 0; i--) {
            Press press = presses.get(i);
            if (press.group().contains(group.get(0))
                    && service.queues.status(press.id()).filter(status -> status.finishedAt() == null).isPresent()) {
                return press.music();
            }
        }
        return service.showsPlaying(group.get(0));
    }

    private void meant(List<Integer> group, boolean music, long at, String what) {
        if (music) {
            world.truth.pressedMusic(group, at, true);
        } else {
            world.truth.pressedSilence(group, at, what);
        }
    }

    /** A play-or-pause that runs and sends the other one counts as that (3.5), if nothing was pressed since. */
    private void sent(boolean play) {
        for (int i = presses.size() - 1; i >= 0; i--) {
            Press press = presses.get(i);
            if (press.id().equals(transport.running)) {
                if (press.toggle() && press.music() != play && latestForItsRooms(i)) {
                    // "The press counts from when it RAN".
                    meant(press.group(), play, world.now(), "DECK_TOGGLE, sent as pause");
                    presses.set(i, new Press(press.id(), press.group(), play, true, press.at()));
                }
                return;
            }
        }
    }

    private boolean latestForItsRooms(int at) {
        List<Integer> group = presses.get(at).group();
        return presses.subList(at + 1, presses.size()).stream()
            .allMatch(later -> Collections.disjoint(later.group(), group));
    }

    /** A grouping command from the deck: no wish for music or silence, only the groups change. */
    private void grouping(int number, Scenario.Kind kind, int other) {
        String room = service.roomKey(number);
        try {
            if (kind == Scenario.Kind.DECK_UNGROUP) {
                service.commands.ungroup(room, "deck");
            } else if (kind == Scenario.Kind.DECK_GROUP_TOGGLE) {
                service.commands.groupToggle(room, "deck");
            } else {
                service.commands.group(room, JsonMapper.shared().createObjectNode().put("to",
                    service.roomKey(other)), "deck");
            }
        } catch (CommandRejectedException refused) {
            world.log("the grouping is refused: " + refused.getMessage());
        }
    }

    /** What a press asks the room to hold from now on, if it names something. */
    private void choose(List<Integer> group, Scenario.Kind kind, String alias) {
        String chosen = switch (kind) {
            case DECK_FAVOURITE -> alias;
            case DECK_ITEM -> ITEM;
            case DECK_STREAM -> Household.STREAM;
            default -> null;
        };
        if (chosen != null) {
            group.forEach(member -> {
                world.truth.room(member).chosen = chosen;
                world.truth.room(member).chosenSent = false;
            });
        }
    }

    private CommandId send(String room, Scenario.Kind kind, String alias) {
        ObjectNode body = JsonMapper.shared().createObjectNode();
        return switch (kind) {
            case DECK_FAVOURITE -> service.commands.favourite(room, alias, body, "deck");
            case DECK_PLAY -> service.commands.transport(room, TransportSpec.Action.PLAY, "deck");
            case DECK_PAUSE -> service.commands.transport(room, TransportSpec.Action.PAUSE, "deck");
            case DECK_TOGGLE -> service.commands.transport(room, TransportSpec.Action.PLAYPAUSE, "deck");
            case DECK_PREVIOUS -> service.commands.transport(room, TransportSpec.Action.PREVIOUS, "deck");
            case DECK_STREAM -> service.commands.stream(room, body.put("url", Household.STREAM), "deck");
            case DECK_ITEM -> {
                body.putObject("item").put("provider", "apple-music").put("type", "track").put("id", "1440857781");
                yield service.commands.item(room, body, "deck");
            }
            default -> service.commands.transport(room, TransportSpec.Action.NEXT, "deck");
        };
    }

    private void press(int number, Scenario.Kind kind, int value) {
        List<Integer> group = household.groups.of(number);
        String room = service.roomKey(number);
        boolean music = kind != Scenario.Kind.DECK_PAUSE
            && !(kind == Scenario.Kind.DECK_TOGGLE && shownPlaying(group));
        long at = world.now();
        String alias = value % 4 == 1 ? OTHER_ALIAS : ALIAS;
        meant(group, music, at, kind.name());
        if (music) {
            group.forEach(member -> {
                world.speaker(member).wantedSince = true;
                world.speaker(member).switchedAway = false;
            });
        }
        choose(group, kind, alias);
        try {
            presses.add(new Press(send(room, kind, alias), group, music, kind == Scenario.Kind.DECK_TOGGLE, at));
        } catch (CommandRejectedException refused) {
            world.log("the press is refused: " + refused.getMessage());
        }
    }
}
