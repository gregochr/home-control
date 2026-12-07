package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandQueues;
import org.gregochr.home.sonos.device.Group;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;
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

    /**
     * Creates the enqueue path.
     *
     * @param rooms finds a room by key
     * @param transport the speakers, for the cached topology and health
     * @param queues the platform's command queues
     * @param settings the owner's configuration (the volume step)
     */
    public SonosCommands(RoomLookup rooms, SonosTransport transport, CommandQueues queues, SonosSettings settings) {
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
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        available(entry, topology, true);
        return queues.enqueue(SonosKinds.room(entry.key()), new TransportSpec(action), clientId);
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
        return queues.enqueue(SonosKinds.room(entry.key()),
            new VolumeStepSpec(direction, 1, settings.volumeStep(), entry.volumeCap()), clientId);
    }

    /**
     * Queues setting one room's volume.
     *
     * @param room the room key
     * @param body {@code {"value": 0-100}}
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId setVolume(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        int value = Validation.volume(body);
        available(entry, topology, false);
        return queues.enqueue(SonosKinds.room(entry.key()), new SetVolumeSpec(value, entry.volumeCap()), clientId);
    }

    /**
     * Queues setting every room of the room's group to one volume.
     *
     * @param room the room key
     * @param body {@code {"value": 0-100}}
     * @param clientId the caller
     * @return the command's id
     */
    public CommandId groupVolume(String room, JsonNode body, String clientId) {
        Topology topology = household();
        Catalogue.RoomEntry entry = rooms.find(room);
        int value = Validation.volume(body);
        available(entry, topology, false);
        return queues.enqueue(SonosKinds.room(entry.key()), new GroupVolumeSpec(value), clientId);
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

    private void available(Catalogue.RoomEntry entry, Topology topology, boolean needsCoordinator) {
        if (entry.sleeping()) {
            throw SonosProblems.roomOffline("The room's speaker is asleep");
        }
        check(entry.player(), "The room is offline");
        if (needsCoordinator) {
            Optional<PlayerId> coordinator = topology.groupOf(entry.player()).map(Group::coordinator);
            if (coordinator.isPresent() && !coordinator.get().equals(entry.player())) {
                check(coordinator.get(), "The room's group coordinator is offline");
            }
        }
    }

    private void check(PlayerId player, String offlineDetail) {
        PlayerStatus status = transport.status(player);
        if (status.apiDisabled()) {
            throw SonosProblems.roomApiDisabled();
        }
        if (!status.online()) {
            throw SonosProblems.roomOffline(offlineDetail);
        }
    }
}
