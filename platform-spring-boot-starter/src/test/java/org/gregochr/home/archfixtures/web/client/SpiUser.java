package org.gregochr.home.archfixtures.web.client;

import org.gregochr.home.platform.web.HomePlatformWebAutoConfiguration;
import org.gregochr.home.platform.web.spi.ServiceDescriptor;

/** A client that uses the starter's public wiring: the spi types and the web auto-configuration. */
public final class SpiUser {

    /** An spi type. */
    public ServiceDescriptor descriptor;

    /** The web auto-configuration. */
    public HomePlatformWebAutoConfiguration wiring;
}
