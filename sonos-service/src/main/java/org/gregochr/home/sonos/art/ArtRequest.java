package org.gregochr.home.sonos.art;

/**
 * What a client asked of an art endpoint, as the service needs it.
 *
 * @param ifNoneMatch the {@code If-None-Match} header, or null
 * @param accepts what the {@code Accept} header admits
 */
public record ArtRequest(String ifNoneMatch, Accepts accepts) {

    /** What an {@code Accept} header admits. */
    @FunctionalInterface
    public interface Accepts {

        /**
         * Tells whether a media type is acceptable to the client.
         *
         * @param mediaType a media type such as {@code image/jpeg}
         * @return true if the {@code Accept} header admits it
         */
        boolean admits(String mediaType);
    }

    /**
     * Tells whether {@code If-None-Match} names an id: one of its entity tags, weak or strong, is the id.
     *
     * @param artId the art's current id
     * @return true if the client's copy is current
     */
    boolean matches(String artId) {
        if (ifNoneMatch == null) {
            return false;
        }
        for (String tag : ifNoneMatch.split(",")) {
            String trimmed = tag.strip();
            if ("*".equals(trimmed)) {
                return true;
            }
            String strong = trimmed.startsWith("W/") ? trimmed.substring(2) : trimmed;
            if (strong.equals("\"" + artId + "\"")) {
                return true;
            }
        }
        return false;
    }
}
