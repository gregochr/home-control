package org.gregochr.home.sonos.room;

import java.util.Set;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.command.CommandFamily;

/** The names this service gives its resources, kinds and command families. */
public final class SonosKinds {

    /** The service's key, the first part of every resource's identity. */
    public static final ResourceKey SERVICE = ResourceKey.of("sonos");
    /** Rooms: one per visible player of the household. */
    public static final ResourceKind ROOMS = ResourceKind.of("rooms");
    /** The household, which has one resource. */
    public static final ResourceKind HOUSEHOLD = ResourceKind.of("household");
    /** The household's resource, the counterpart of Hue's {@code bridge/home}. */
    public static final ResourceId HOME = new ResourceId(SERVICE, HOUSEHOLD, ResourceKey.of("home"));
    /** The family of commands that replace a room's volume. */
    public static final CommandFamily VOLUME = CommandFamily.of("volume");
    /** The family of commands that change which group a room is in. */
    public static final CommandFamily GROUPING = CommandFamily.of("grouping");
    /** The family of commands that mute or unmute a room. */
    public static final CommandFamily MUTE = CommandFamily.of("mute");
    /**
     * The families a regroup or a volume write gives up the settling of. A settling {@link #MUTE} is not among them:
     * neither changes whether a room is muted, so its settling must survive until the speaker's own report.
     */
    public static final Set<CommandFamily> VOLUME_AND_GROUPING = Set.of(VOLUME, GROUPING);

    private SonosKinds() {
    }

    /**
     * The resource of a room.
     *
     * @param key the room's key
     * @return the resource
     */
    public static ResourceId room(ResourceKey key) {
        return new ResourceId(SERVICE, ROOMS, key);
    }
}
