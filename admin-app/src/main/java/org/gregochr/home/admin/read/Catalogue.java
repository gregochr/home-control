package org.gregochr.home.admin.read;

import java.util.List;

/**
 * What a service's catalogue says: the display names of the keys the state speaks in, how each key is held, what has
 * no key, and the households found. For names the catalogue only names things; which things exist is the state's to
 * say (STEP-8, "Page consistency rules").
 *
 * @param entries every entry of the lists the app reads, in the catalogue's order
 * @param unresolved what has no usable key or matched nothing, in the catalogue's order
 * @param households the households found (Sonos only; empty for Hue)
 */
public record Catalogue(List<CatalogueEntry> entries, List<Unresolved> unresolved, List<Household> households) {

    /** A catalogue that names nothing, for a page whose catalogue read failed. */
    public static final Catalogue EMPTY = new Catalogue(List.of(), List.of(), List.of());

    /**
     * Copies the lists.
     *
     * @throws NullPointerException if a list is null
     */
    public Catalogue {
        entries = List.copyOf(entries);
        unresolved = List.copyOf(unresolved);
        households = List.copyOf(households);
    }

    /**
     * Gives what to call a thing: its display name, or its key when the catalogue has no entry or no name for it.
     *
     * @param kind the kind, such as {@code rooms}
     * @param key the key
     * @return the name; the key itself (the empty text for an empty key) when there is none
     */
    public String nameOf(String kind, String key) {
        return entries.stream().filter(entry -> entry.kind().equals(kind) && entry.key().equals(key))
            .map(CatalogueEntry::name).filter(name -> !name.isBlank()).findFirst().orElse(key);
    }
}
