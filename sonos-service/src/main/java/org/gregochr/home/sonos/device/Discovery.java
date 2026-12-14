package org.gregochr.home.sonos.device;

/** How the household was found. */
public enum Discovery {
    /** A speaker answered the SSDP search. */
    SSDP,
    /** A speaker answered the mDNS search (and none confirmed by SSDP). */
    MDNS,
    /** A speaker named by {@code seed-ips} answered. */
    SEED,
    /** No speaker has answered. */
    NONE
}
