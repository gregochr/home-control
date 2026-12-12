package org.gregochr.home.admin.read;

/**
 * One thing a service has discovered, as the catalogue names it.
 *
 * @param kind the list it is in: {@code rooms}, {@code zones}, {@code scenes}, {@code lights} or {@code favourites}
 * @param key its key
 * @param name its display name, cleaned; empty when the catalogue gave none
 */
public record CatalogueEntry(String kind, String key, String name) {
}
