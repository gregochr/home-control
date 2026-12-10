package org.gregochr.home.archfixtures.web.client;

import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.text.DeviceText;

/** A client that uses the platform's public parts: its resource key and its text rules. */
public final class TextUser {

    /** A platform type. */
    public ResourceKey key;

    /**
     * Cleans a name.
     *
     * @param name the name
     * @return the clean name
     */
    public String clean(String name) {
        return DeviceText.sanitize(name, 10);
    }
}
