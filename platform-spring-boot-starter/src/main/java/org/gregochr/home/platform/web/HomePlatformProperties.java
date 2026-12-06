package org.gregochr.home.platform.web;

import java.time.Duration;
import java.util.List;

import org.springframework.boot.context.properties.ConfigurationProperties;
import org.springframework.boot.context.properties.bind.DefaultValue;

/**
 * The starter's own properties.
 *
 * @param allowedHosts host names, besides IP literals and {@code localhost}, that a request's {@code Host} header
 *     may carry, such as a Tailscale MagicDNS name; names only, the port is ignored; default none
 * @param shutdownDrain how long shutdown lets the command queues drain before it drops what is left
 */
@ConfigurationProperties("home")
public record HomePlatformProperties(@DefaultValue List<String> allowedHosts,
        @DefaultValue("8s") Duration shutdownDrain) {
}
