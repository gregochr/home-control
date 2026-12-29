package org.gregochr.home.sonos.model;

import java.net.InetSocketAddress;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.Player;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.testing.FakeIds;

/** Who is grouped with whom, who is away, and what the service is told of it. */
final class Groups {

    private final Household household;
    private final World world;
    private final List<List<Integer>> groups = new ArrayList<>();
    private long readSeq;
    private long lastDelivery;
    private long changedAt = Long.MIN_VALUE / 2;

    Groups(Household household) {
        this.household = household;
        this.world = household.world;
        for (Speaker speaker : world.speakers) {
            groups.add(new ArrayList<>(List.of(speaker.number)));
        }
    }

    /** The rooms of a room's group, the coordinator first. */
    List<Integer> of(int number) {
        return List.copyOf(mutable(number));
    }

    private List<Integer> mutable(int number) {
        return groups.stream().filter(group -> group.contains(number)).findFirst().orElseThrow();
    }

    Speaker head(int number) {
        return world.speaker(mutable(number).get(0));
    }

    Topology topology() {
        List<Player> players = new ArrayList<>();
        List<Group> made = new ArrayList<>();
        for (Speaker speaker : world.speakers) {
            if (!speaker.vanished) {
                players.add(new Player(FakeIds.player(speaker.number), "Room " + speaker.number,
                    new InetSocketAddress(speaker.address, 1400), 1));
            }
        }
        for (List<Integer> group : groups) {
            List<PlayerId> present = group.stream().filter(number -> !world.speaker(number).vanished)
                .map(FakeIds::player).toList();
            if (!present.isEmpty()) {
                made.add(new Group(present.get(0), present));
            }
        }
        return new Topology(players, made, List.of(), List.of(), readSeq);
    }

    /** Whether the grouping changed less than {@code nanos} ago. */
    boolean changedWithin(long nanos) {
        return world.now() - changedAt < nanos;
    }

    private void tell() {
        changedAt = world.now();
        readSeq++;
        Topology now = topology();
        long at = Math.max(lastDelivery, world.now() + world.reportDelay(0) * 1_000_000L);
        lastDelivery = at;
        world.in((at - world.now()) / 1_000_000L, () -> {
            world.log("the grouping arrives: " + now.groups().stream()
                .map(group -> group.members().stream().map(id -> FakeIds.PLAYERS.indexOf(id.uuid()) + 1).toList()
                    .toString()).toList());
            household.listeners.forEach(listener -> listener.topologyChanged(now));
        });
    }

    /** A person adds a room to another's group in the Sonos app. */
    void join(int number, int other) {
        List<Integer> into = mutable(other);
        Speaker speaker = world.speaker(number);
        if (into.contains(number) || speaker.vanished || world.speaker(into.get(0)).vanished) {
            return;
        }
        remove(number);
        groups.stream().filter(group -> group == into).findFirst().orElseThrow().add(number);
        household.stop(speaker, TransportState.STOPPED);
        household.report(speaker);
        speaker.uri = "x-rincon:" + FakeIds.player(into.get(0)).uuid();
        // Holding nothing of its own now, whatever was chosen on it before.
        speaker.switchedAway = false;
        world.truth.takeOver(into.get(0), number);
        tell();
    }

    /** A person takes a room out of its group in the Sonos app. */
    void leave(int number) {
        if (mutable(number).size() == 1 || world.speaker(number).vanished) {
            return;
        }
        remove(number);
        groups.add(new ArrayList<>(List.of(number)));
        world.truth.left(number);
        tell();
    }

    /** Takes a room out of its group; a coordinator's stream passes to the next. */
    private void remove(int number) {
        List<Integer> group = mutable(number);
        Speaker speaker = world.speaker(number);
        boolean led = group.get(0) == number;
        group.remove(Integer.valueOf(number));
        if (group.isEmpty()) {
            groups.remove(group);
            return;
        }
        if (led) {
            passOn(speaker, world.speaker(group.get(0)));
        } else {
            household.stop(speaker, TransportState.STOPPED);
            speaker.uri = "";
            speaker.switchedAway = false;
            household.report(speaker);
        }
    }

    private void passOn(Speaker from, Speaker to) {
        TransportState state = from.state;
        ModelStation station = from.station;
        to.uri = from.uri;
        to.track = from.track;
        to.sounding = from.sounding;
        to.usStartedAt = from.usStartedAt;
        to.switchedAway = from.switchedAway;
        to.switchedAt = from.switchedAt;
        to.ourUri = from.ourUri;
        from.switchedAway = false;
        world.truth.heir(from.number, to.number, world.now(), Household.isRelayAddress(to.uri));
        household.stop(from, TransportState.STOPPED);
        household.report(from);
        from.uri = "";
        to.generation++;
        boolean plays = state == TransportState.TRANSITIONING && !household.scripted;
        to.state = plays ? TransportState.PLAYING : state;
        // An heir to a relayed stream not yet connected fetches it itself (assumed, as above).
        if (!household.scripted && station == null && to.state == TransportState.PLAYING && to.onRelay()
                && !from.hollow) {
            station = household.served.apply(to.uri);
        }
        if (station != null && to.state == TransportState.PLAYING) {
            station.connect(to.address);
            to.station = station;
        }
        household.report(to);
    }

    /** A speaker goes from the household, and comes back stopped. */
    void vanish(int number, long millis) {
        Speaker speaker = world.speaker(number);
        if (speaker.vanished || mutable(number).size() > 1) {
            return;
        }
        speaker.vanished = true;
        if (speaker.moving()) {
            household.stoppedOutOfReach(speaker);
        }
        household.stop(speaker, TransportState.STOPPED);
        tell();
        world.in(millis, () -> {
            speaker.vanished = false;
            // Whether it remembers what it held is not known.
            if (world.draws("comes back", number).nextBoolean()) {
                speaker.uri = "";
                speaker.track = "";
                // Holding nothing, there may be nothing to know its music by.
                world.truth.either(List.of(number), "vanished-came-back-empty");
            }
            world.log("speaker " + number + " is back");
            tell();
            household.report(speaker);
        });
    }

    /** The service cannot reach a speaker for a while. */
    void unreachable(int number, long millis) {
        Speaker speaker = world.speaker(number);
        if (!speaker.reachable) {
            return;
        }
        speaker.reachable = false;
        status(number);
        if (speaker.moving() && household.stations.test(speaker.uri)) {
            world.truth.outOfReach(of(number), world.now());
        } else {
            world.truth.goesWithItsDebt(of(number));
        }
        household.losesStream(speaker);
        world.in(millis, () -> {
            speaker.reachable = true;
            world.log("speaker " + number + " is reachable again");
            status(number);
            // Heard again as it is reached: SOUND pays.
            if (speaker.audible() && household.stations.test(speaker.uri) && !speaker.holdsReplaced()) {
                of(number).forEach(world.truth::playing);
            }
            world.truth.backAndSilent(of(number));
            household.report(speaker);
        });
    }

    private void status(int number) {
        world.in(world.reportDelay(number),
            () -> household.listeners.forEach(listener -> listener.statusChanged(FakeIds.player(number))));
    }
}
