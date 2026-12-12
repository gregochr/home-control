package org.gregochr.home.admin.read;

/**
 * One thing a service has discovered, as the catalogue names it.
 *
 * @param kind the list it is in: {@code rooms}, {@code zones}, {@code scenes}, {@code lights} or {@code favourites}
 * @param key its key
 * @param name its display name, cleaned; empty when the catalogue gave none
 * @param id its hashed id, which a pin names; empty when the catalogue gave none or one that is not a well-formed id
 * @param pinned whether its key came from a pin ({@code true}) or from its name ({@code false}); null when the
 *     service did not say, as a service from before {@code pinned} does not
 * @param type a favourite's type ({@code radio}, {@code playlist}, ...); empty for anything else or when not sent
 * @param playable whether a favourite can be played; null when not sent
 * @param art a favourite's art id, which is 16 lower-case hex characters; empty when it has none or sent another form
 * @param group a scene's group, the path of its room or zone such as {@code rooms/lounge}; empty when not sent
 * @param level a scene's intended level in percent; null when not sent
 */
public record CatalogueEntry(String kind, String key, String name, String id, Boolean pinned, String type,
        Boolean playable, String art, String group, Double level) {

    /**
     * Makes an entry that has only what every kind has: no type, playable flag, art, group or level.
     *
     * @param kind the list it is in
     * @param key its key
     * @param name its display name
     * @param id its hashed id
     * @param pinned whether its key came from a pin
     * @return the entry
     */
    public static CatalogueEntry plain(String kind, String key, String name, String id, Boolean pinned) {
        return new CatalogueEntry(kind, key, name, id, pinned, "", null, "", "", null);
    }
}
