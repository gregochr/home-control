package org.gregochr.home.platform.core.media;

import java.util.Objects;
import java.util.Optional;
import java.util.regex.Pattern;
import java.util.stream.Stream;

/**
 * Something a music service holds, to be played: a provider, a type and the provider's id (docs/STEP-12.md section 3,
 * ADR-0040). It says nothing about the player. An id is not a secret, but that of a shared playlist points to a
 * person's, so {@link #toString()} does not show it.
 *
 * @param provider the music service
 * @param type what kind of thing it is
 * @param id the provider's id, which matches the provider's pattern for the type
 */
public record MusicItem(Provider provider, Type type, String id) {

    private static final Pattern NUMBER_ID = Pattern.compile("[0-9]{1,20}");
    private static final Pattern PLAYLIST_ID = Pattern.compile("pl\\.[A-Za-z0-9-]{1,64}");
    private static final Pattern STATION_ID = Pattern.compile("global_svc_[0-9]{1,6}");
    private static final Pattern NO_ID = Pattern.compile("(?!)");

    /** The music services a player can be asked to play from. */
    public enum Provider {

        /** Apple Music. */
        APPLE_MUSIC("apple-music"),

        /** Global Player, the radio stations of Global. */
        GLOBAL_PLAYER("global-player");

        private final String label;

        Provider(String label) {
            this.label = label;
        }

        /**
         * The name the API uses.
         *
         * @return for example {@code apple-music}
         */
        public String label() {
            return label;
        }

        /**
         * Whether the provider has items of a type.
         *
         * @param type the type
         * @return true if it does
         */
        public boolean has(Type type) {
            return switch (this) {
                case APPLE_MUSIC -> type != Type.STATION;
                case GLOBAL_PLAYER -> type == Type.STATION;
            };
        }

        /**
         * The provider of an API name.
         *
         * @param label the name, matched exactly
         * @return the provider, or empty if there is none of that name
         */
        public static Optional<Provider> of(String label) {
            return Stream.of(values()).filter(provider -> provider.label.equals(label)).findFirst();
        }
    }

    /** The kinds of item. */
    public enum Type {

        /** A playlist. */
        PLAYLIST("playlist"),

        /** An album. */
        ALBUM("album"),

        /** One song. */
        TRACK("track"),

        /** A radio station. */
        STATION("station");

        private final String label;

        Type(String label) {
            this.label = label;
        }

        /**
         * The name the API uses.
         *
         * @return for example {@code playlist}
         */
        public String label() {
            return label;
        }

        /**
         * The type of an API name.
         *
         * @param label the name, matched exactly
         * @return the type, or empty if there is none of that name
         */
        public static Optional<Type> of(String label) {
            return Stream.of(values()).filter(type -> type.label.equals(label)).findFirst();
        }
    }

    /**
     * Whether a text is a provider's id of a type. A type that a provider does not have has no ids of it: a new
     * provider or type does not compile until it is answered for here.
     *
     * @param provider the music service
     * @param type the type
     * @param id the text
     * @return true if it matches the provider's pattern for the type
     */
    public static boolean isId(Provider provider, Type type, String id) {
        Pattern pattern = switch (provider) {
            case APPLE_MUSIC -> switch (type) {
                case PLAYLIST -> PLAYLIST_ID;
                case ALBUM, TRACK -> NUMBER_ID;
                case STATION -> NO_ID;
            };
            case GLOBAL_PLAYER -> switch (type) {
                case STATION -> STATION_ID;
                case PLAYLIST, ALBUM, TRACK -> NO_ID;
            };
        };
        return pattern.matcher(id).matches();
    }

    /**
     * Checks the parts, so that no id reaches a speaker without matching its pattern.
     *
     * @throws NullPointerException if a part is null
     * @throws IllegalArgumentException if the id does not match the pattern of the type
     */
    public MusicItem {
        Objects.requireNonNull(provider, "provider");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(id, "id");
        if (!isId(provider, type, id)) {
            throw new IllegalArgumentException("Not a valid id of type " + type.label());
        }
    }

    /**
     * The item as one word, for problems.
     *
     * @return {@code <provider>:<type>:<id>}
     */
    public String key() {
        return provider.label() + ":" + type.label() + ":" + id;
    }

    @Override
    public String toString() {
        return "MusicItem[" + provider.label() + ":" + type.label() + "]";
    }
}
