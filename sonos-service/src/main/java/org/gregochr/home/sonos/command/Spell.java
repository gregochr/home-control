package org.gregochr.home.sonos.command;

/**
 * A debt made because the speaker was lost to us, not by a load. {@code address} is what it was then known to hold, or
 * null where the debt was a load's to begin with; {@code unspoken} until its first word after; {@code unheard} where
 * only its listener was lost.
 */
record Spell(String address, boolean unspoken, boolean unheard) {
}
