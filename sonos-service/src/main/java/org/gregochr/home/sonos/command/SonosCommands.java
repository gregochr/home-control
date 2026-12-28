package org.gregochr.home.sonos.command;

import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Optional;
import java.util.Set;
import java.util.TreeSet;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.platform.core.command.CommandStatus;
import org.gregochr.home.platform.core.command.RampCommands;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.SonosTransport;
import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.room.Catalogue;
import org.gregochr.home.sonos.room.RoomLookup;
import org.gregochr.home.sonos.room.SonosKinds;
import org.gregochr.home.sonos.room.SonosProblems;
import org.gregochr.home.sonos.room.SonosSettings;
import tools.jackson.databind.JsonNode;

/**
 * The enqueue path of every command endpoint. It answers the cheap questions synchronously, in a fixed order, and
 * only then hands the command to the room's queue:
 * <ol>
 *   <li>no topology yet, or every speaker refusing the service: 503;
 *   <li>the room key: 404 if unknown or gone;
 *   <li>for a favourite, its alias: 404, and the favourites cache is asked to read again;
 *   <li>the body: 400;
 *   <li>availability from the speakers' cached health: the room's player, and for a transport command its
 *       coordinator, offline or refusing the service: 503;
 *   <li>the queue (which may answer 429).
 * </ol>
 */
public final class SonosCommands {

    private final RoomLookup rooms;
    private final SonosTransport transport;
    private final CommandQueues queues;
    private final SonosSettings settings;
    private final Runnable refreshFavourites;
    private final RampIntake intake;
    private final CommandCounts counts;

    /**
     * Creates the enqueue path.
     *
     * @param rooms finds a room by key
     * @param transport the speakers, for the cached topology and health
     * @param queues the platform's command queues
     * @param settings the owner's configuration (the volume step, the default coordinator)
     * @param refreshFavourites asks the favourites cache for one coalesced read, when an alias is not found
     * @param intake turns a ramp body into its command
     */
    public SonosCommands(RoomLookup rooms, SonosTransport transport, CommandQueues queues, SonosSettings settings,
                         Runnable refreshFavourites, RampIntake intake) {
        this(rooms, transport, queues, settings, refreshFavourites, intake, new CommandCounts(transport));
    }

    /**
     * Creates the enqueue path, counting the commands a reload is guarded by into {@code counts}.
     *
     * @param rooms finds a room by key
     * @param transport the speakers
     * @param queues the platform's command queues
     * @param settings the owner's configuration
     * @param refreshFavourites asks the favourites cache for one coalesced read
     * @param intake turns a ramp body into its command
     * @param counts the accepted commands of each room
     */
    public SonosCommands(RoomLookup rooms, SonosTransport transport, CommandQueues queues, SonosSettings settings,
                         Runnable refreshFavourites, RampIntake intake, CommandCounts counts) {
        this.counts = counts;
        this.intake = intake;
        this.refreshFavourites = refreshFavourites;
        this.rooms = rooms;
        this.transport = transport;
        this.queues = queues;
        this.settings = settings;
    }

    /**
     * Queues play, pause, playpause, next or previous.
     *
     * @param room the room key
     * @param action which action
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId transport(String room, TransportSpec.Action action, String clientId) {
        Optional<Mark> pressed = rooms.findOptional(room)
            .map(found -> counts.press(List.of(found.player()), () -> wants(found.player(), action)));
        Catalogue.RoomEntry entry = transportRoom(room);
        boolean wish = action == TransportSpec.Action.PLAY || action == TransportSpec.Action.PLAYPAUSE;
        List<PlayerId> players = List.of(entry.player());
        return queues.enqueueTelling(SonosKinds.room(entry.key()), new TransportSpec(action), clientId, command -> {
            counts.accepted(players);
            counts.pressed(players, command.id());
            counts.asked(players, command.id());
            pressed.ifPresent(press -> counts.queued(command.id(), press));
            if (wish) {
                counts.wished(command, players);
            }
        });
    }

    /**
     * What a transport command is taken for until it has run. A play-or-pause goes by what was shown: what a command
     * still to run asks, else what the speaker last reported.
     */
    private Intents.Wants wants(PlayerId player, TransportSpec.Action action) {
        return switch (action) {
            case PAUSE -> Intents.Wants.SILENCE;
            case PLAYPAUSE -> shownPlaying(player) ? Intents.Wants.SILENCE : Intents.Wants.MUSIC;
            case PLAY, NEXT, PREVIOUS -> Intents.Wants.MUSIC;
        };
    }

    private boolean shownPlaying(PlayerId player) {
        boolean waiting = counts.pending(player, id -> queues.status(id)
            .filter(status -> status.phase() != CommandStatus.Phase.FINAL).isPresent());
        return waiting ? !counts.silent(player) : rooms.showsPlaying(player);
    }

    /** The room a transport command is for, if it can take one. */
    private Catalogue.RoomEntry transportRoom(String room) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        available(entry, topology, true);
        return entry;
    }

    /**
     * Queues volume up or down.
     *
     * @param room the room key
     * @param direction up or down
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId volumeStep(String room, VolumeStepSpec.Direction direction, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()),
            new VolumeStepSpec(direction, 1, settings.volumeStep(), entry.volumeCap()), clientId,
                counts.pressing(named(entry)));
    }

    /**
     * Queues muting, unmuting or toggling one room's own player.
     *
     * @param room the room key
     * @param action mute, unmute or toggle
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId mute(String room, MuteSpec.Action action, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), new MuteSpec(action), clientId,
            counts.pressing(named(entry)));
    }

    /**
     * Queues setting one room's volume.
     *
     * @param room the room key
     * @param body {@code {"volume": 0-100}}
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId setVolume(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        int value = Validation.volume(body);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), new SetVolumeSpec(value, entry.volumeCap()),
            clientId,
            counts.pressing(named(entry)));
    }

    /**
     * Queues a volume ramp on the room.
     *
     * @param room the room key
     * @param body {@code {"rampKey", "curve", "from"?, "to", "durationMs", "startAt"?, "thenOff"?}}
     * @param clientId the caller
     * @return the command's id; a re-post of the same key and body while the ramp is queued or running is the
     *     ramp's own id
     */
    public CommandId ramp(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        RampSpec spec = intake.spec(body);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), spec, clientId, counts.counting(named(entry)));
    }

    /**
     * Cancels the room's ramp. It makes no device call and skips the offline and queue-full checks, because
     * cancelling must work when the speaker is offline or the queue is full.
     *
     * @param room the room key
     * @param rampKey only the ramp with this key, or any ramp if null
     * @return what was done
     */
    public RampCommands.Cancellation cancelRamp(String room, String rampKey) {
        Catalogue.RoomEntry entry = rooms.find(room);
        counts.pressed(List.of(entry.player()), null);
        return RampCommands.cancel(queues, SonosKinds.room(entry.key()), rampKey);
    }

    /**
     * Queues setting every room of the room's group to one volume.
     *
     * @param room the room key
     * @param body {@code {"volume": 0-100}}
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId groupVolume(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        int value = Validation.volume(body);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), new GroupVolumeSpec(value), clientId,
            counts.pressing(named(entry)));
    }

    /**
     * Queues joining the group of another room, which is the default coordinator's when the body names none.
     *
     * @param room the room key
     * @param body {@code {"to": "room_key"}}, or none
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId group(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        String named = Validation.to(body);
        String to = named == null ? defaultCoordinator() : named;
        Catalogue.RoomEntry target = rooms.findOptional(to).orElseThrow(() -> named == null
            ? SonosProblems.invalid("The default coordinator is not a room", "no-default-coordinator")
            : SonosProblems.invalid("to is not a room of this household", "unknown-target"));
        if (target.key().equals(entry.key())) {
            throw SonosProblems.selfJoin();
        }
        available(entry, topology, false);
        available(target, topology, true);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), GroupingSpec.group(entry.key().value(), to),
            clientId,
            counts.counting(named(entry, target)));
    }

    /**
     * Queues leaving the room's group to be on its own.
     *
     * @param room the room key
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId ungroup(String room, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        available(entry, topology, false);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), GroupingSpec.ungroup(entry.key().value()), clientId,
            counts.counting(named(entry)));
    }

    /**
     * Queues joining the default coordinator's group, or leaving it if the room is already in it.
     *
     * @param room the room key
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId groupToggle(String room, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        String to = defaultCoordinator();
        Catalogue.RoomEntry target = rooms.findOptional(to)
            .orElseThrow(() -> SonosProblems.invalid("The default coordinator is not a room",
                "no-default-coordinator"));
        if (target.key().equals(entry.key())) {
            throw SonosProblems.selfJoin();
        }
        available(entry, topology, false);
        available(target, topology, !together(entry, target, topology));
        return queues.enqueueTelling(SonosKinds.room(entry.key()), GroupingSpec.toggle(entry.key().value(), to),
            clientId,
            counts.counting(named(entry, target)));
    }

    /**
     * Queues playing a favourite on the room, optionally on a set of rooms at a volume.
     *
     * @param room the room key
     * @param alias the favourite's key
     * @param body {@code {"members": [...], "volume": 0-100}}, both optional, or none
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId favourite(String room, String alias, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        Catalogue.FavouriteEntry favourite = rooms.favourite(alias).orElseThrow(() -> {
            refreshFavourites.run();
            return SonosProblems.unknownFavourite();
        });
        List<String> members = members(entry, body);
        Integer volume = Validation.optionalVolume(body);
        Validation.noShuffle(body);
        List<PlayerId> players = players(entry, members);
        Mark pressed = counts.press(players, () -> Intents.Wants.MUSIC);
        // A play that names members skips the coordinator check: its write phase decides who the coordinator is.
        available(entry, topology, members == null);
        return queues.enqueueTelling(SonosKinds.room(entry.key()),
            new FavouriteSpec(favourite.key().value(), favourite.id(), members, volume), clientId, command -> {
                counts.acceptedPlay(players);
                counts.pressed(players, command.id());
                counts.asked(players, command.id());
                counts.wished(command, players);
                counts.queued(command.id(), pressed);
            });
    }

    /**
     * Queues playing a stream URL on the room, optionally on a set of rooms at a volume.
     *
     * @param room the room key
     * @param body {@code {"url": "...", "title": "...", "members": [...], "volume": 0-100}}
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId stream(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        Validation.stream(body);
        List<String> members = members(entry, body);
        Integer volume = Validation.optionalVolume(body);
        Validation.noShuffle(body);
        List<PlayerId> players = players(entry, members);
        Mark pressed = counts.press(players, () -> Intents.Wants.MUSIC);
        // A play that names members skips the coordinator check: its write phase decides who the coordinator is.
        available(entry, topology, members == null);
        return queues.enqueueTelling(SonosKinds.room(entry.key()),
            new StreamSpec(Validation.stream(body), members, volume), clientId, command -> {
                counts.accepted(players);
                counts.pressed(players, command.id());
                counts.asked(players, command.id());
                counts.wished(command, players);
                counts.queued(command.id(), pressed);
            });
    }

    /**
     * Queues playing a music service's item on the room, optionally on a set of rooms at a volume.
     *
     * @param room the room key
     * @param body {@code {"item": {...}}} or {@code {"link": "..."}}, with {@code title}, {@code shuffle},
     *     {@code members} and {@code volume} optional
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId item(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        var target = Validation.item(body);
        List<String> members = members(entry, body);
        Integer volume = Validation.optionalVolume(body);
        List<PlayerId> players = players(entry, members);
        Mark pressed = counts.press(players, () -> Intents.Wants.MUSIC);
        // A play that names members skips the coordinator check: its write phase decides who the coordinator is.
        available(entry, topology, members == null);
        var spec = Validation.itemSpec(target, members, volume);
        return queues.enqueueTelling(SonosKinds.room(entry.key()), spec, clientId,
            command -> {
                counts.accepted(players);
                counts.pressed(players, command.id());
                counts.asked(players, command.id());
                counts.wished(command, players);
                counts.queued(command.id(), pressed);
            });
    }

    /**
     * The rooms a command names. The queue counts them when it accepts the command, before the command can run, so that
     * a reload decided earlier sends nothing, and a command the queue refuses ends no claim on a room.
     */
    private static List<PlayerId> named(Catalogue.RoomEntry... rooms) {
        return Arrays.stream(rooms).map(Catalogue.RoomEntry::player).toList();
    }

    private List<PlayerId> players(Catalogue.RoomEntry entry, List<String> members) {
        List<PlayerId> players = new ArrayList<>(List.of(entry.player()));
        if (members != null) {
            members.forEach(key -> rooms.findOptional(key).ifPresent(room -> players.add(room.player())));
        }
        return players;
    }

    private String defaultCoordinator() {
        if (settings.defaultCoordinator() == null) {
            throw SonosProblems.invalid("No room is named and no default coordinator is configured",
                "no-default-coordinator");
        }
        return settings.defaultCoordinator().value();
    }

    /** The members of a play body: null to keep the grouping, else keys that are rooms, without this one or repeats. */
    private List<String> members(Catalogue.RoomEntry entry, JsonNode body) {
        List<String> members = Validation.members(body);
        if (members == null) {
            return null;
        }
        Set<String> seen = new HashSet<>();
        Set<String> unknown = new TreeSet<>();
        List<Catalogue.RoomEntry> found = new ArrayList<>();
        for (String key : members) {
            if (key.equals(entry.key().value()) || !seen.add(key)) {
                throw SonosProblems.invalid("members must not repeat a room or name the room itself");
            }
            Optional<Catalogue.RoomEntry> room = rooms.findOptional(key);
            if (room.isEmpty()) {
                unknown.add(Validation.keyForError(key));
            } else {
                found.add(room.get());
            }
        }
        if (!unknown.isEmpty()) {
            throw SonosProblems.invalidMembers(String.join(",", unknown));
        }
        if (!found.stream().allMatch(this::reachable)) {
            throw SonosProblems.roomOffline("A member room is offline");
        }
        return members;
    }

    private boolean reachable(Catalogue.RoomEntry member) {
        return !member.sleeping() && transport.status(member.player()).usable();
    }

    private Topology household() {
        Topology topology = transport.topology().orElseThrow(SonosProblems::householdOffline);
        boolean refused = !topology.players().isEmpty()
            && topology.players().stream().allMatch(player -> transport.status(player.id()).apiDisabled());
        if (refused) {
            throw SonosProblems.householdApiDisabled();
        }
        return topology;
    }

    /** Whether the two rooms are in one group now, so that a toggle would leave it rather than join. */
    private static boolean together(Catalogue.RoomEntry entry, Catalogue.RoomEntry target, Topology topology) {
        Optional<PlayerId> own = topology.coordinatorOf(entry.player());
        return own.isPresent() && own.equals(topology.coordinatorOf(target.player()));
    }

    private void available(Catalogue.RoomEntry entry, Topology topology, boolean needsCoordinator) {
        if (entry.sleeping()) {
            throw SonosProblems.roomOffline("The room's speaker is asleep");
        }
        check(entry.player(), "The room is offline");
        if (needsCoordinator) {
            Optional<PlayerId> coordinator = topology.coordinatorOf(entry.player());
            if (coordinator.isPresent() && !coordinator.get().equals(entry.player())) {
                check(coordinator.get(), "The room's group coordinator is offline");
            }
        }
    }

    private void check(PlayerId player, String offlineDetail) {
        SonosProblems.requireUsable(transport.status(player), offlineDetail);
    }
}
