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
 */
public record CatalogueEntry(String kind, String key, String name, String id, Boolean pinned) {
}
