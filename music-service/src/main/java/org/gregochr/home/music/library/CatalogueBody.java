package org.gregochr.home.music.library;

import java.util.List;

/**
 * The body of {@code GET /v1/catalogue}.
 *
 * @param entries the entries, in the order of the file
 * @param providers the providers, with what each can search
 */
public record CatalogueBody(List<CatalogueEntry> entries, List<CatalogueProvider> providers) {

    /** Copies the lists. */
    public CatalogueBody {
        entries = List.copyOf(entries);
        providers = List.copyOf(providers);
    }

    /**
     * One entry.
     *
     * @param key its key
     * @param id a hash of the key
     * @param name what it is called
     * @param item what it plays
     * @param shuffle whether to shuffle, or null
     * @param artist the artist, or null
     * @param art the path of the picture, or null
     */
    public record CatalogueEntry(String key, String id, String name, ItemBody item, Boolean shuffle, String artist,
            String art) {

        @Override
        public String toString() {
            return "CatalogueEntry[" + key + "]";
        }
    }

    /**
     * One provider.
     *
     * @param provider its name
     * @param types the kinds of item the list can hold from it
     * @param search the kinds that can be searched
     */
    public record CatalogueProvider(String provider, List<String> types, List<String> search) {

        /** Copies the lists. */
        public CatalogueProvider {
            types = List.copyOf(types);
            search = List.copyOf(search);
        }
    }
}
