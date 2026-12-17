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
 * @param ramps what a ramp request may ask of time (STEP-9 2.1)
 */
@ConfigurationProperties("home")
public record HomePlatformProperties(@DefaultValue List<String> allowedHosts,
        @DefaultValue("8s") Duration shutdownDrain, @DefaultValue Ramps ramps) {

    /**
     * What a ramp request may ask of time. Both keys are optional.
     *
     * @param maxDuration the longest a ramp may last, and how far behind its start may be; default 4 hours
     * @param maxLead how far ahead a ramp may start; default 1 hour
     */
    public record Ramps(@DefaultValue("4h") Duration maxDuration, @DefaultValue("1h") Duration maxLead) {

        /**
         * Checks that both are positive.
         *
         * @throws IllegalArgumentException if a limit is zero or negative
         */
        public Ramps {
            if (!maxDuration.isPositive() || !maxLead.isPositive()) {
                throw new IllegalArgumentException("home.ramps.max-duration and home.ramps.max-lead must be positive");
            }
        }
    }

    /**
     * Checks that every allowed host is a bare name.
     *
     * @throws IllegalArgumentException if an entry carries a port (or is an IPv6 literal, which needs none)
     */
    public HomePlatformProperties {
        for (String host : allowedHosts) {
            if (host.indexOf(':') >= 0) {
                throw new IllegalArgumentException("home.allowed-hosts entry '" + host
                    + "' has a port or a colon; list the host name alone, the port is ignored");
            }
        }
    }
}
