package org.gregochr.home.sonos.room;

import java.util.HashMap;
import java.util.Map;
import org.gregochr.home.sonos.device.PlayerId;

/**
 * The streams this run has sent to a player and not had a play answered Ok for since: the player may be loaded with
 * one, so nobody can say it has no title (ADR-0045). Only media keys are held, never an address. Every call is made
 * under the assembler's lock.
 */
final class SentStreams {

    /** By player, the media key of each and whether the player has been heard loaded with it. */
    private final Map<PlayerId, Map<String, Boolean>> sent = new HashMap<>();

    /** A stream is about to be sent; {@code loaded} is the key of what the player was last heard loaded with. */
    void sending(PlayerId player, String key, String loaded) {
        sent.computeIfAbsent(player, id -> new HashMap<>()).put(key, key.equals(loaded));
    }

    /** A play to this player answered Ok, so it has that and none sent before. */
    void taken(PlayerId player) {
        sent.remove(player);
    }

    /** What the player now says it is loaded with: one it was heard with and has left is done with. */
    void heard(PlayerId player, String loaded) {
        Map<String, Boolean> keys = sent.get(player);
        if (keys != null) {
            keys.entrySet().removeIf(entry -> entry.getValue() && !entry.getKey().equals(loaded));
            keys.computeIfPresent(loaded, (key, was) -> true);
        }
    }

    boolean holds(PlayerId player, String key) {
        return sent.getOrDefault(player, Map.of()).keySet().stream().anyMatch(held -> held.equals(key));
    }
}
