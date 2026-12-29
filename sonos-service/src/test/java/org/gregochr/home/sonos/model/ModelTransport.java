package org.gregochr.home.sonos.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.Deadlines;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.device.Playing;
import org.gregochr.home.sonos.device.RelaySource;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;

/** The calls to the speakers: each takes time, may fail before or after doing it, and is judged as it arrives. */
final class ModelTransport extends QuietTransport {

    /** A wire fault waiting for the next write to a room. */
    enum Fault { NONE, BEFORE, AFTER }

    final Fault[] faults;
    private final long[] landsAfter;
    /** Whether the command running now is one of the service's own reloads. */
    boolean reloading;
    /** Told what a command really sent: true for a Play, false for a Pause. */
    Consumer<Boolean> sent = play -> { };
    /** The last reload whose load with play was judged. */
    private Object judged;
    /** The command running now. */
    Object running;
    final Judge judge;
    /** What people do inside our next load: so long after its address is sent. */
    final List<Anchored> anchored = new ArrayList<>();
    /** The station's own address of a catalogue favourite, by the id the service calls it by. */
    Function<String, String> uriOf = id -> null;
    private final Household household;
    private final World world;
    private final List<Favourite> favourites;

    ModelTransport(Household household, List<Favourite> favourites) {
        this.household = household;
        this.judge = new Judge(household);
        this.world = household.world;
        this.favourites = favourites;
        this.faults = new Fault[world.speakers.size()];
        this.landsAfter = new long[world.speakers.size()];
        java.util.Arrays.fill(faults, Fault.NONE);
    }

    private static int number(PlayerId player) {
        return FakeIds.PLAYERS.indexOf(player.uuid()) + 1;
    }

    private Speaker speaker(PlayerId player) {
        return world.speaker(number(player));
    }

    @Override
    <T> CallResult<T> call(PlayerId player, Step step, Supplier<CallResult<T>> work) {
        Speaker speaker = speaker(player);
        world.spend(world.latency());
        CallResult<T> done = !speaker.reachable || speaker.vanished ? notDone(step) : work.get();
        return done;
    }

    private <T> CallResult<T> write(PlayerId player, Step step, String what, Supplier<CallResult<T>> work) {
        return call(player, step, () -> {
            int index = number(player) - 1;
            Fault fault = faults[index];
            faults[index] = Fault.NONE;
            String by = reloading ? "reload" : "command";
            if (fault == Fault.BEFORE) {
                CallResult<T> failed = notDone(step);
                world.log(by + ": " + what + " to " + number(player) + " fails, not done (" + failed.kind() + ")");
                speaker(player).replacedByUs |= step == Step.SET_URI && failed instanceof CallResult.TimedOut<T>;
                return failed;
            }
            world.log(by + ": " + what + " to " + number(player)
                + (fault == Fault.AFTER ? ", done, but no answer" : ""));
            CallResult<T> done = work.get();
            if (step == Step.SET_URI) {
                speaker(player).answerLost = fault == Fault.AFTER;
            }
            return fault == Fault.AFTER ? new CallResult.TimedOut<>(step) : done;
        });
    }

    /**
     * A call that never reached the speaker: the client can tell (no route), or only that no answer came in time. Which
     * of the two a real failure gives is the network's, so both are drawn.
     */
    private <T> CallResult<T> notDone(Step step) {
        return world.random.nextBoolean() ? CallResult.noRoute(step) : new CallResult.TimedOut<>(step);
    }

    /** The room's next address is timed out here and taken by the speaker so much later. */
    void timesOutAndLands(int number, long after) {
        landsAfter[number - 1] = after;
    }

    /** The address a timed-out load sent arrives: the speaker takes it and stands stopped, with no Play. */
    private void lands(Speaker speaker, String uri) {
        if (speaker.vanished || !speaker.reachable) {
            return;
        }
        world.log("the timed-out load lands on " + speaker.number + ": " + Household.kind(uri));
        world.reach("late landing" + (speaker.ourUri.equals(uri) ? "" : " of an older load"));
        boolean moving = speaker.moving();
        household.stop(speaker, TransportState.STOPPED);
        world.truth.either(household.groups.of(speaker.number), "late-landing");
        speaker.uri = uri;
        speaker.track = Household.trackOf(uri);
        speaker.setAt = world.now();
        speaker.playAnsweredAt = Long.MIN_VALUE;
        speaker.replacedByUs = false;
        if (moving) {
            household.report(speaker);
        }
        household.report(speaker);
    }

    /** Something done {@code after} milliseconds into a load of ours. */
    record Anchored(long after, Runnable what) {
    }

    private CallResult<Void> setUri(PlayerId player, String uri) {
        return setUri(player, uri, true);
    }

    private CallResult<Void> setUri(PlayerId player, String uri, boolean play) {
        Speaker to = speaker(player);
        long late = landsAfter[to.number - 1];
        if (late > 0 && to.reachable && !to.vanished) {
            landsAfter[to.number - 1] = 0;
            to.replacedByUs = true;
            to.ourUri = uri;
            world.log("set " + Household.kind(uri) + " to " + to.number + " times out, and will land");
            world.in(late, () -> lands(to, uri));
            return call(player, Step.SET_URI, () -> new CallResult.TimedOut<>(Step.SET_URI));
        }
        return write(player, Step.SET_URI, "set " + Household.kind(uri), () -> {
            Speaker speaker = speaker(player);
            boolean moving = speaker.moving();
            anchored.forEach(each -> world.in(each.after(), each.what()));
            anchored.clear();
            household.stop(speaker, TransportState.STOPPED);
            // Any load ends an earlier move's connection check.
            world.truth.loaded(household.groups.of(speaker.number));
            if (reloading) {
                stoppedByOurLoad(speaker, uri, moving, play);
            }
            speaker.uri = uri;
            if (!reloading) {
                judge.received(speaker, uri);
            }
            speaker.ourUri = uri;
            speaker.switchedAway = false;
            speaker.relayedAt = Household.isRelayAddress(uri) ? world.now() : speaker.relayedAt;
            speaker.setAt = world.now();
            speaker.replacedByUs = false;
            speaker.loadSeen = false;
            speaker.playAnsweredAt = Long.MIN_VALUE;
            speaker.track = Household.trackOf(uri);
            if (moving) {
                household.reportOwnStop(speaker);
            }
            return new CallResult.Ok<>(null);
        });
    }

    /** A reload has taken an address: music it stopped is owed, and a move's connection is now to be checked. */
    private void stoppedByOurLoad(Speaker speaker, String uri, boolean moving, boolean play) {
        List<Integer> group = household.groups.of(speaker.number);
        if (moving) {
            world.truth.ourFailure(group, world.now(), true);
            if (play && Household.isRelayAddress(uri)) {
                world.truth.moved(group);
            }
        }
    }

    private CallResult<Void> sendPlay(PlayerId player, boolean ofAMove) {
        CallResult<Void> answered = write(player, Step.PLAY, "Play", () -> {
            Speaker speaker = speaker(player);
            if (!speaker.uri.isEmpty() && speaker.state != TransportState.PLAYING) {
                household.start(speaker, true, ofAMove);
            }
            return new CallResult.Ok<>(null);
        });
        speaker(player).playAnsweredAt = world.now();
        return answered;
    }

    @Override
    public CallResult<Void> play(PlayerId coordinator, Deadline deadline) {
        if (reloading && running.equals(judged)) {
            // The second Play of a load already judged: only silence asked since forbids it.
            world.truth.startOfPlaying(household.groups.of(number(coordinator))).forEach(world::violated);
        } else if (reloading) {
            judgeStart(coordinator);
        } else {
            sent.accept(true);
            ran(coordinator);
            pressed(coordinator);
        }
        return sendPlay(coordinator, reloading);
    }

    /** Version 3, section 2: a debt is "made when a load of ours with Play goes out". */
    private void arm(PlayerId coordinator, boolean replaces) {
        world.truth.armedByPress(household.groups.of(number(coordinator)), world.now(), replaces);
    }

    /**
     * Version 3, section 2, PRESSED: "a plain play, next, previous RAN on a room holding our relay's address, or the
     * station's own while a debt for it is open".
     */
    private void pressed(PlayerId coordinator) {
        Speaker speaker = speaker(coordinator);
        // Section 2: "A plain play of a room that has SOUND is HEARD at the press."
        if (Household.ourStation(speaker.uri) && speaker.audible()) {
            household.groups.of(speaker.number).forEach(world.truth::playing);
        }
        boolean owedDirect = Household.ourStation(speaker.uri) && world.truth.holdsDebt(speaker.number);
        if (speaker.onRelay() || owedDirect) {
            arm(coordinator, false);
        }
    }

    /** A command's Play or load has gone out. */
    private void ran(PlayerId coordinator) {
        world.truth.pressRan(household.groups.of(number(coordinator)), world.now());
    }

    /** A start by the service's own doing, of a speaker that may or may not be playing. */
    private void judgeStart(PlayerId coordinator) {
        Speaker speaker = speaker(coordinator);
        List<Integer> group = household.groups.of(speaker.number);
        List<String> broken = speaker.moving() ? world.truth.startOfPlaying(group)
            : world.truth.startOfStopped(group, world.now());
        broken.forEach(world::violated);
    }

    @Override
    public CallResult<Void> load(PlayerId coordinator, Favourite favourite, String relayUri, boolean play,
            Deadlines deadlines) {
        String uri = relayUri == null ? favourite.uri() : relayUri;
        Speaker speaker = speaker(coordinator);
        world.log("reload of " + speaker.number + ": load " + Household.kind(uri) + (play ? " and play" : ", keep"));
        sentByRelay(relayUri, favourite);
        if (!play && relayUri == null && speaker.onRelay()) {
            speaker.swappedAt = world.now();
        }
        boolean move = relayUri != null && !speaker.onRelay() && speaker.audible();
        CallResult<Void> set = setUriJudged(coordinator, favourite, uri, play);
        if (play && !move) {
            countTry(speaker, set);
        }
        if (play && relayUri == null && !reloading) {
            speaker(coordinator).directAt = world.now();
        }
        judged = play ? running : judged;
        return play ? answered(speaker, move, set.flatMap(done -> sendPlay(coordinator, true))) : set;
    }

    private CallResult<Void> answered(Speaker speaker, boolean move, CallResult<Void> played) {
        if (reloading && !move && played instanceof CallResult.Ok<Void>) {
            world.truth.restoreAnswered(household.groups.of(speaker.number));
        }
        return played;
    }

    private void sentByRelay(String relayUri, Favourite favourite) {
        if (relayUri != null) {
            judge.relayed(relayUri, favourite.uri());
        }
    }

    /** A load with Play of a reload's, not a move, is a try, unless "it certainly never arrived". */
    private void countTry(Speaker speaker, CallResult<Void> set) {
        boolean arrived = !(set instanceof CallResult.Failure<Void> failed
            && failed.equals(CallResult.noRoute(Step.SET_URI)));
        if (reloading && !judge.shuttingDown && arrived) {
            world.truth.tried(household.groups.of(speaker.number), world.now()).forEach(world::violated);
        }
    }

    /** A load is judged as it is sent, by what the speaker is really doing then. */
    private CallResult<Void> setUriJudged(PlayerId coordinator, Favourite favourite, String uri, boolean play) {
        Speaker speaker = speaker(coordinator);
        List<Integer> group = household.groups.of(speaker.number);
        boolean moving = speaker.moving();
        judge.load(speaker, favourite.uri(), uri, play);
        if (reloading) {
            judge.leftAsSwitched(speaker, favourite.uri(), uri);
        }
        if (reloading && !play) {
            judge.quietSwap(speaker);
        }
        speaker.ourStation = favourite.uri();
        if (Household.isRelayAddress(uri)) {
            // While the last intent is silence a room is left as it is: no move at all, with or without a Play.
            world.truth.moveOfSilenced(group).forEach(world::violated);
        }
        if (play && moving) {
            world.truth.startOfPlaying(group).forEach(world::violated);
        } else if (play) {
            world.truth.startOfStopped(group, world.now()).forEach(world::violated);
        } else if (speaker.state == TransportState.PLAYING
                && group.stream().noneMatch(member -> world.truth.room(member).silenced)) {
            if (world.truth.appStartUnheard(group)) {
                String kind = world.truth.unheardKind(group);
                world.truth.either(group, kind);
                world.truth.ambiguous(kind);
            } else {
                world.violated("R7: a load without a play stops music that is playing, room " + speaker.number);
            }
        }
        return setUri(coordinator, uri, play);
    }

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, Deadlines deadlines) {
        String uri = favourite(favouriteId).uri();
        ran(coordinator);
        arm(coordinator, true);
        return setUri(coordinator, uri).flatMap(done -> sendPlay(coordinator, false))
            .map(done -> new FavouritePlay(FavouritePlay.Kind.PLAYED, uri));
    }

    @Override
    public CallResult<FavouritePlay> playFavourite(PlayerId coordinator, String favouriteId, RelaySource relay,
            Deadlines deadlines) {
        Favourite favourite = favourite(favouriteId);
        if (!relay.favouriteUri().equals(favourite.uri())) {
            return playFavourite(coordinator, favouriteId, deadlines);
        }
        judge.relayed(relay.relayUri(), favourite.uri());
        ran(coordinator);
        arm(coordinator, true);
        CallResult<Void> relayed = setUri(coordinator, relay.relayUri())
            .flatMap(done -> sendPlay(coordinator, false));
        if (relayed instanceof CallResult.Ok<Void>) {
            return new CallResult.Ok<>(new FavouritePlay(FavouritePlay.Kind.PLAYED, favourite.uri(), favourite,
                false));
        }
        return playFavourite(coordinator, favouriteId, deadlines).map(
            done -> new FavouritePlay(done.kind(), done.uri(), null, true));
    }

    private Favourite favourite(String id) {
        String uri = uriOf.apply(id);
        return favourites.stream().filter(each -> each.uri().equals(uri)).findFirst().orElseThrow();
    }

    @Override
    public CallResult<Playing> playing(PlayerId coordinator, Deadlines deadlines) {
        return call(coordinator, Step.TRANSPORT_INFO, () -> {
            Speaker speaker = speaker(coordinator);
            household.shown(speaker.number, speaker.state, speaker.sounding);
            speaker.loadSeen |= speaker.state == TransportState.PLAYING;
            speaker.readAt = world.now();
            world.log("read of " + speaker.number + ": " + speaker.state + " " + Household.kind(speaker.uri));
            return new CallResult.Ok<>(new Playing(speaker.state, speaker.uri, speaker.track));
        });
    }

    @Override
    public CallResult<TransportState> transportInfo(PlayerId player, Deadline deadline) {
        return call(player, Step.TRANSPORT_INFO, () -> {
            Speaker speaker = speaker(player);
            household.shown(speaker.number, speaker.state, speaker.sounding);
            return new CallResult.Ok<>(speaker.state);
        });
    }

    @Override
    public CallResult<Void> pause(PlayerId coordinator, Deadline deadline) {
        if (!reloading) {
            sent.accept(false);
            world.truth.pauseSent(household.groups.of(number(coordinator)));
        }
        return write(coordinator, Step.PAUSE, "Pause", () -> {
            Speaker speaker = speaker(coordinator);
            world.truth.silenceReached(household.groups.of(speaker.number));
            if (speaker.moving()) {
                household.stop(speaker, world.pausedState());
                household.report(speaker);
            }
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> clear(PlayerId coordinator, Deadline deadline) {
        return write(coordinator, Step.SET_URI, "clear", () -> {
            Speaker speaker = speaker(coordinator);
            household.stop(speaker, TransportState.STOPPED);
            speaker.uri = "";
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> next(PlayerId coordinator, Deadline deadline) {
        ran(coordinator);
        pressed(coordinator);
        return write(coordinator, Step.NEXT, "Next", () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Void> previous(PlayerId coordinator, Deadline deadline) {
        ran(coordinator);
        pressed(coordinator);
        return write(coordinator, Step.PREVIOUS, "Previous", () -> new CallResult.Ok<>(null));
    }

    @Override
    public CallResult<Topology> readTopology(PlayerId from, Deadline deadline) {
        return call(from, Step.READ_TOPOLOGY, () -> new CallResult.Ok<>(household.groups.topology()));
    }

    @Override
    public CallResult<List<Favourite>> favourites(PlayerId from, Deadline deadline) {
        return call(from, Step.BROWSE, () -> new CallResult.Ok<>(favourites));
    }

    @Override
    public CallResult<List<Favourite>> favourites(Deadline deadline) {
        return new CallResult.Ok<>(favourites);
    }

    @Override
    public CallResult<Void> join(PlayerId player, PlayerId coordinator, Deadline deadline) {
        return call(player, Step.JOIN, () -> {
            household.groups.join(number(player), number(coordinator));
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> leave(PlayerId player, Deadline deadline) {
        return call(player, Step.LEAVE, () -> {
            household.groups.leave(number(player));
            return new CallResult.Ok<>(null);
        });
    }

    @Override
    public CallResult<Void> playStream(PlayerId coordinator, StreamTarget stream, Deadlines deadlines) {
        return content(coordinator, Household.STREAM);
    }

    @Override
    public CallResult<Void> playItem(PlayerId coordinator, ItemTarget target, Deadlines addDeadlines,
            Deadlines deadlines) {
        return content(coordinator, Household.ITEM_URI);
    }

    private CallResult<Void> content(PlayerId coordinator, String uri) {
        ran(coordinator);
        world.truth.replacedByPress(household.groups.of(number(coordinator)));
        return setUri(coordinator, uri).flatMap(done -> sendPlay(coordinator, false));
    }

    @Override
    public Optional<Topology> topology() {
        return Optional.of(household.groups.topology());
    }

    @Override
    public PlayerStatus status(PlayerId player) {
        return new PlayerStatus(speaker(player).reachable, false);
    }

    @Override
    public void addListener(DeviceListener listener) {
        household.listeners.add(listener);
    }
}
