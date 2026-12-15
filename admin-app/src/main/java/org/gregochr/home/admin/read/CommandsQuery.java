package org.gregochr.home.admin.read;

import java.util.List;
import java.util.Objects;
import java.util.Optional;
import java.util.function.Predicate;
import java.util.regex.Pattern;

import org.gregochr.home.platform.core.ResourceKey;

/**
 * What the Commands page was asked for, checked: a value of this type is always valid, so everything that reads
 * it (the links, the reads of the services, the detail panel) can use it without checking again. An absent value is
 * the empty text.
 *
 * @param service {@code sonos} or {@code hue} to show one service, or empty for both
 * @param status one of {@link #STATUSES} to show only those outcomes, or empty
 * @param client a {@link ResourceKey} to show only that client's commands, or empty
 * @param resource a {@code kind/key} path to show only that resource's commands, or empty
 * @param id a lowercase UUID, to show that command in the detail panel (only with a {@code service}), or empty
 */
public record CommandsQuery(String service, String status, String client, String resource, String id) {

    /** The service name of sonos-service. */
    public static final String SONOS = "sonos";

    /** The service name of hue-service. */
    public static final String HUE = "hue";

    /** The final statuses the status filter offers, in the order the page lists them. */
    public static final List<String> STATUSES = List.of("succeeded", "failed", "merged", "superseded",
        "dropped_stale", "abandoned", "cancelled");

    /** The query with nothing asked for. */
    public static final CommandsQuery NONE = new CommandsQuery("", "", "", "", "");

    private static final Pattern COMMAND_ID = Pattern.compile(
        "[0-9a-f]{8}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{4}-[0-9a-f]{12}");

    /**
     * Checks every part.
     *
     * @throws NullPointerException if a part is null
     * @throws IllegalArgumentException if a part is not valid, or an id is given with no service
     */
    public CommandsQuery {
        Objects.requireNonNull(service, "service");
        Objects.requireNonNull(status, "status");
        Objects.requireNonNull(client, "client");
        Objects.requireNonNull(resource, "resource");
        Objects.requireNonNull(id, "id");
        require(optional(service, CommandsQuery::isService), "not a service");
        require(optional(status, STATUSES::contains), "not a status");
        require(optional(client, CommandsQuery::isClient), "not a client");
        require(optional(resource, CommandsQuery::isResource), "not a resource");
        require(optional(id, CommandsQuery::isCommandId), "not a command id");
        require(id.isEmpty() || !service.isEmpty(), "a command id needs its service");
    }

    /**
     * Checks what a request asked for. An absent value is null or empty.
     *
     * @param service the {@code service} parameter
     * @param status the {@code status} parameter
     * @param client the {@code client} parameter
     * @param resource the {@code resource} parameter
     * @param id the {@code id} parameter
     * @return the query, or empty if any value is not valid
     */
    public static Optional<CommandsQuery> parse(String service, String status, String client, String resource,
            String id) {
        try {
            return Optional.of(new CommandsQuery(orEmpty(service), orEmpty(status), orEmpty(client),
                orEmpty(resource), orEmpty(id)));
        } catch (IllegalArgumentException e) {
            return Optional.empty();
        }
    }

    /**
     * Tells whether a text is a client id the services would accept as a filter.
     *
     * @param text the text, possibly null
     * @return true for a {@link ResourceKey}
     */
    public static boolean isClient(String text) {
        return ResourceKey.isValid(text);
    }

    /**
     * Tells whether a text is a resource path, {@code kind/key}, of two keys.
     *
     * @param text the text, possibly null
     * @return true for two keys with one slash between
     */
    public static boolean isResource(String text) {
        if (text == null) {
            return false;
        }
        String[] parts = text.split("/", -1);
        return parts.length == 2 && ResourceKey.isValid(parts[0]) && ResourceKey.isValid(parts[1]);
    }

    /**
     * Tells whether a text is a command id: a lowercase UUID.
     *
     * @param text the text, possibly null
     * @return true for a lowercase UUID
     */
    public static boolean isCommandId(String text) {
        return text != null && COMMAND_ID.matcher(text).matches();
    }

    /**
     * Tells whether a service's section is shown.
     *
     * @param name {@link #SONOS} or {@link #HUE}
     * @return true when no service was chosen or it is this one
     */
    public boolean shows(String name) {
        return service.isEmpty() || service.equals(name);
    }

    /**
     * Tells whether the detail panel was asked for.
     *
     * @return true when there is an id
     */
    public boolean hasId() {
        return !id.isEmpty();
    }

    private static boolean isService(String text) {
        return SONOS.equals(text) || HUE.equals(text);
    }

    private static boolean optional(String text, Predicate<String> valid) {
        return text.isEmpty() || valid.test(text);
    }

    private static void require(boolean ok, String message) {
        if (!ok) {
            throw new IllegalArgumentException(message);
        }
    }

    private static String orEmpty(String text) {
        return text == null ? "" : text;
    }
}
