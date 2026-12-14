package org.gregochr.home.admin.read;

/**
 * What sonos-service says about itself in {@code household/home}, for the health card. Every member the service left
 * out, or sent as another type, is null (unknown).
 *
 * @param online whether any player is usable
 * @param playersFound how many visible players the last topology listed
 * @param discovery how the speakers were found: {@code ssdp}, {@code mdns}, {@code seed} or {@code none}
 * @param apiDisabled whether any player refuses the service
 * @param eventsSilent whether a speaker subscription delivered no event
 * @param unresolved how many things have no usable key
 */
public record SonosStatus(Boolean online, Integer playersFound, String discovery, Boolean apiDisabled,
        Boolean eventsSilent, Integer unresolved) {

    /** What a card has when the state held no status resource. */
    public static final SonosStatus UNKNOWN = new SonosStatus(null, null, null, null, null, null);
}
