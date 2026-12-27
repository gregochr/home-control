package org.gregochr.home.sonos.upnp;

/**
 * One {@code item} or {@code container} of a DIDL-Lite document, as read. The texts a person sees are cleaned
 * (control characters and {@code $(} stripped, cut to 200 characters, {@code ZPSTR_} placeholders absent); the
 * now-playing text, the URI and the metadata are kept exactly as they came.
 *
 * @param id the {@code id} attribute
 * @param title {@code dc:title}, or null
 * @param creator {@code dc:creator}, or null
 * @param album {@code upnp:album}, or null
 * @param upnpClass {@code upnp:class}, or null
 * @param streamContent {@code r:streamContent}, not yet cleaned, or null
 * @param res the {@code res} text, or null
 * @param type {@code r:type}, or null
 * @param resMd {@code r:resMD} as a string, unescaped once, or null
 * @param albumArtUri {@code upnp:albumArtURI}, stripped and unescaped once, or null
 */
record DidlItem(String id, String title, String creator, String album, String upnpClass, String streamContent,
                String res, String type, String resMd, String albumArtUri) {

    @Override
    public String toString() {
        return "DidlItem[type=" + type + "]";
    }
}
