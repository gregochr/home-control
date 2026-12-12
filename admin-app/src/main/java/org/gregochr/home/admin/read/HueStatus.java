package org.gregochr.home.admin.read;

/**
 * What hue-service says about itself in {@code bridge/home}, for the health card. Every member the service left out,
 * or sent as another type, is null (unknown).
 *
 * @param online whether commands can work
 * @param tlsFailed whether the bridge's certificate, pin or identity did not verify
 * @param keyRejected whether the bridge refused the app key
 * @param unresolved how many things have no usable key
 */
public record HueStatus(Boolean online, Boolean tlsFailed, Boolean keyRejected, Integer unresolved) {

    /** What a card has when the state held no status resource. */
    public static final HueStatus UNKNOWN = new HueStatus(null, null, null, null);
}
