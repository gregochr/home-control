package org.gregochr.home.admin.read;

import java.util.List;

/**
 * What a service's catalogue says: the display names of the keys the state speaks in. The catalogue only names things;
 * which things exist is the state's to say (STEP-8, "Page consistency rules").
 *
 * @param entries every entry of the lists the app reads, in the catalogue's order
 */
public record Catalogue(List<CatalogueEntry> entries) {

    /** A catalogue that names nothing, for a page whose catalogue read failed. */
    public static final Catalogue EMPTY = new Catalogue(List.of());

    /**
     * Copies the entries.
     *
     * @throws NullPointerException if the list is null
     */
    public Catalogue {
        entries = List.copyOf(entries);
    }

    /**
     * Gives what to call a thing: its display name, or its key when the catalogue has no entry or no name for it.
     *
     * @param kind the kind, such as {@code rooms}
     * @param key the key
     * @return a non-empty text
     */
    public String nameOf(String kind, String key) {
        return entries.stream().filter(entry -> entry.kind().equals(kind) && entry.key().equals(key))
            .map(CatalogueEntry::name).filter(name -> !name.isBlank()).findFirst().orElse(key);
    }
}
