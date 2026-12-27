package org.gregochr.home.music.library;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.naming.DeviceIds;

/** The service's name and resources. */
public final class LibraryKinds {

    /** The service's name. */
    public static final ResourceKey SERVICE = ResourceKey.of("music");

    /** The service-status resource, {@code library/home}. */
    public static final ResourceId HOME = new ResourceId(SERVICE, ResourceKind.of("library"), ResourceKey.of("home"));

    private static final ResourceKind ENTRIES = ResourceKind.of("entries");

    private LibraryKinds() {
    }

    /**
     * The resource of an entry, {@code entries/{key}}.
     *
     * @param key the entry's key
     * @return the resource
     */
    public static ResourceId entry(ResourceKey key) {
        return new ResourceId(SERVICE, ENTRIES, key);
    }

    static String entryId(ResourceKey key) {
        return DeviceIds.of("entry:", key.value());
    }

    static String homeId() {
        return DeviceIds.of("library:", HOME.key().value());
    }
}
