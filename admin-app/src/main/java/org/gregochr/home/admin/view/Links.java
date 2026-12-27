package org.gregochr.home.admin.view;

import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;

/**
 * Builds the addresses of the Commands page (STEP-8, 8c). A template can never write the start or the query of an
 * address (the template rules), so every link is built here, with each value encoded, and printed whole after the
 * template's own {@code /}. Every value is one the page has already checked, and encoding means that even a value that
 * slipped through could not change the shape of the address.
 */
public final class Links {

    /** The Commands page's path, without its leading slash. */
    public static final String COMMANDS_PATH = "commands";

    /** The Favourites and scenes page's path, without its leading slash. */
    public static final String CATALOGUE_PATH = "catalogue";

    /** The Music page's path, without its leading slash. */
    public static final String MUSIC_PATH = "music";

    private Links() {
    }

    /**
     * Builds the address of a room's art: the art relay's path and the art's id as {@code v}. The id is in the query,
     * never the path, because a path is what the request log prints.
     *
     * @param room the room's key, already checked
     * @param art the art id, already checked
     * @return the path and query, without a leading slash
     */
    public static String roomArt(String room, String art) {
        return art("rooms", room, art);
    }

    /**
     * Builds the address of a favourite's art.
     *
     * @param alias the favourite's key, already checked
     * @param art the art id, already checked
     * @return the path and query, without a leading slash
     */
    public static String favouriteArt(String alias, String art) {
        return art("favourites", alias, art);
    }

    private static String art(String kind, String key, String art) {
        return "art/sonos/" + kind + "/" + URLEncoder.encode(key, StandardCharsets.UTF_8) + "?v="
            + URLEncoder.encode(art, StandardCharsets.UTF_8);
    }

    /**
     * Builds the address of the Commands page with some parameters. A parameter that is empty is left out, so the
     * address of a page with nothing asked for is the bare path.
     *
     * @param service the {@code service} parameter, or empty
     * @param status the {@code status} parameter, or empty
     * @param client the {@code client} parameter, or empty
     * @param resource the {@code resource} parameter, or empty
     * @param id the {@code id} parameter, or empty
     * @return the path and query, without a leading slash
     */
    public static String commands(String service, String status, String client, String resource, String id) {
        StringBuilder link = new StringBuilder(COMMANDS_PATH);
        char separator = '?';
        String[][] parameters = {{"service", service}, {"status", status}, {"client", client},
            {"resource", resource}, {"id", id}};
        for (String[] parameter : parameters) {
            if (!parameter[1].isEmpty()) {
                link.append(separator).append(parameter[0]).append('=')
                    .append(URLEncoder.encode(parameter[1], StandardCharsets.UTF_8));
                separator = '&';
            }
        }
        return link.toString();
    }
}
