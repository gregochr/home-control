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

/** Plays one scenario against the real service and judges it. */
final class Sim {

    private static final String ALIAS = "radio_one";

    private final World world;
    private final Household household;
    private final ModelTransport transport;
    private final List<Favourite> favourites = List.of(new Favourite("FV:2/1", "Radio One",
        FavouriteType.INSTANT_PLAY, Household.FAVOURITE_URI, "<DIDL/>", "object.item.audioItem.audioBroadcast"));
    private final List<Press> presses = new ArrayList<>();
    private Service service;

    private record Press(CommandId id, List<Integer> group, boolean music, boolean toggle, long at) {
    }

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
            pass(Duration.ofMillis(event.gap()));
            world.log("== " + event.kind() + " room " + event.room() + " (" + event.value() + ")");
            apply(event, scenario.rooms());
            service.pump();
        }
        settle();
    }

    /** Lets the world go quiet, then judges what is owed. */
    private void settle() {
        world.quiet = true;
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
        world.run(time, () -> service.pump());
    }

    private void judge() {
        for (Speaker speaker : world.speakers) {
            int number = speaker.number;
            if (household.groups.head(number) != speaker) {
                continue;
            }
            Truth.Room room = world.truth.room(number);
            if (room.silenced && room.doubt == null && speaker.moving() && speaker.usStartedAt != Long.MIN_VALUE
                    && speaker.usStartedAt - room.silencedAt > 0) {
                world.violated("R1: after quiet, room " + number + " plays by our doing, though silenced by "
                    + room.silencedBy);
            }
            // Owed at the moment the world went quiet and still owed now.
            if (world.truth.owed(number, world.now()) && !speaker.moving()) {
                judgeOwed(speaker, room);
            }
        }
    }

    private void judgeOwed(Speaker speaker, Truth.Room room) {
        if (room.unseenStart) {
            world.truth.ambiguous(Truth.CROSSING);
        } else if (!room.pressedHere && !room.startHeard) {
            world.truth.ambiguous(Truth.UNHEARD);
        } else {
            world.violated("LIVENESS R4: room " + speaker.number + " is owed its music and is " + speaker.state
                + " " + Household.kind(speaker.uri));
        }
    }

    private void apply(Scenario.Event event, int rooms) throws InterruptedException {
        int number = event.room();
        int value = event.value();
        switch (event.kind()) {
            case DECK_FAVOURITE, DECK_PLAY, DECK_PAUSE, DECK_TOGGLE, DECK_NEXT -> press(number, event.kind());
            case APP_PLAY -> household.appPlay(number);
            case APP_STOP -> household.appStop(number, TransportState.STOPPED);
            case APP_PAUSE -> household.appStop(number, TransportState.PAUSED);
            case APP_GROUP -> household.groups.join(number, 1 + value % rooms);
            case APP_UNGROUP -> household.groups.leave(number);
            case SETTLE -> settle();
            default -> trouble(event);
        }
    }

    private void trouble(Scenario.Event event) throws InterruptedException {
        int number = event.room();
        int value = event.value();
        switch (event.kind()) {
            case UNREACHABLE -> {
                household.cutOffSince[number - 1] = world.now();
                household.groups.unreachable(number, 3_000 + value * 60L);
            }
            case VANISH -> household.groups.vanish(number, 3_000 + value * 60L);
            case STATION_SILENT -> silence(number, value);
            case FAIL_BEFORE -> transport.faults[number - 1] = ModelTransport.Fault.BEFORE;
            case FAIL_AFTER -> transport.faults[number - 1] = ModelTransport.Fault.AFTER;
            case STALL -> service.stalledUntil = world.now() + Duration.ofMillis(1_000 + value * 40L).toNanos();
            case LOSE_REPORTS -> world.losingUntil = world.now() + Duration.ofMillis(2_000 + value * 8L).toNanos();
            case RESTART -> restart(true);
            case CRASH -> restart(false);
            case WALL_STEP -> world.clock.jumpTo(world.clock.instant().plusSeconds(value % 2 == 0 ? 3_600 : -3_600));
            default -> throw new IllegalStateException(event.kind().name());
        }
    }

    private void restart(boolean clean) throws InterruptedException {
        if (clean) {
            service.shutDown();
        } else {
            service.crash();
            world.speakers.forEach(speaker -> speaker.leftOver = speaker.onRelay());
            world.speakers.forEach(speaker -> world.truth.debtLost(speaker.number));
        }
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
        service = new Service(household, transport, favourites);
    }

    private void silence(int number, int value) {
        ModelStation station = household.groups.head(number).station;
        if (station == null) {
            return;
        }
        station.silent(true);
        long since = world.now();
        // The speaker has buffer left (3.5): well over the ten seconds the service allows a station.
        world.in(25_000, () -> {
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
                    meant(press.group(), play, press.at(), "DECK_TOGGLE, sent as pause");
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

    private void press(int number, Scenario.Kind kind) {
        List<Integer> group = household.groups.of(number);
        String room = service.roomKey(number);
        boolean music = kind != Scenario.Kind.DECK_PAUSE
            && !(kind == Scenario.Kind.DECK_TOGGLE && shownPlaying(group));
        long at = world.now();
        meant(group, music, at, kind.name());
        try {
            var id = switch (kind) {
                case DECK_FAVOURITE -> service.commands.favourite(room, ALIAS,
                    JsonMapper.shared().createObjectNode(), "deck");
                case DECK_PLAY -> service.commands.transport(room, TransportSpec.Action.PLAY, "deck");
                case DECK_PAUSE -> service.commands.transport(room, TransportSpec.Action.PAUSE, "deck");
                case DECK_TOGGLE -> service.commands.transport(room, TransportSpec.Action.PLAYPAUSE, "deck");
                default -> service.commands.transport(room, TransportSpec.Action.NEXT, "deck");
            };
            presses.add(new Press(id, group, music, kind == Scenario.Kind.DECK_TOGGLE, at));
        } catch (CommandRejectedException refused) {
            world.log("the press is refused: " + refused.getMessage());
        }
    }
}
