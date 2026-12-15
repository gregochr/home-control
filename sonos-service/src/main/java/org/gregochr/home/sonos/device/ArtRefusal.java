package org.gregochr.home.sonos.device;

import java.util.Locale;

/** Why an art fetch was refused, by a rule and not by the speaker. The name is safe to log. */
public enum ArtRefusal {
    /** The player's address is not one the endpoint policy accepts. */
    ENDPOINT,
    /** The player's address is outside the subnet the service advertises on, or that subnet is unknown. */
    SUBNET,
    /** The player's address is in the tailnet range, 100.64.0.0/10. */
    TAILNET,
    /** The player's address is one of the host's own. */
    OWN_ADDRESS,
    /** The target built from the address and the path does not have the address as its authority. */
    AUTHORITY,
    /** The speaker answered with a redirect, which is never followed. */
    REDIRECT,
    /** The answer's status or {@code Content-Type} is not an image of an allowed type. */
    CONTENT_TYPE,
    /** The bytes are not an image, or not the type the header said. */
    CONTENT,
    /** The body is over the size cap. */
    TOO_LARGE,
    /** The image is zero-sized, or over the dimension limits. */
    DIMENSIONS,
    /** An outside host's answer broke a framing or header rule (ADR-0032), or was not a 200 or a refusal. */
    BAD_RESPONSE,
    /** An outside host's name has no answer, too many answers, or an address that may not be connected to. */
    ADDRESS;

    /**
     * A short name for logs.
     *
     * @return the name, lower case with dashes
     */
    public String label() {
        return name().toLowerCase(Locale.ROOT).replace('_', '-');
    }
}
