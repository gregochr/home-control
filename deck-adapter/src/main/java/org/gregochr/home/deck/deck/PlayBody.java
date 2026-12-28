package org.gregochr.home.deck.deck;

import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.platform.core.media.MusicItem;
import tools.jackson.databind.json.JsonMapper;

/**
 * The part of a play request's body that a button takes from a variable (docs/STEP-12B.md section 5):
 * {@code "item":{...}}, then {@code ,"title":"<name>"} when the entry's name is harmless, then {@code ,"shuffle":...}
 * when the entry says so. The button writes the braces and its own members around it. The JSON mapper writes it from
 * checked values only.
 *
 * <p>The name goes through Companion, which puts the variable's text into the body and would expand a variable named
 * in it. So it is given only if every character is a letter or digit of any language, a space, or one of
 * {@code ' - & . , ! + ( ) : /}: a list of what is allowed, so that what nobody thought of is left out. A name with
 * anything else, a surrogate pair included, is not cleaned up; there is just no title. That is of the name as the deck
 * reads it: the music service has cleaned the file's of control and direction marks, and the deck cleans what it is
 * served again. sonos-service guards its own input whatever a client sends.
 */
final class PlayBody {

    /** The service's own limit for a title (docs/API.md, {@code POST /v1/rooms/{room}/item}). */
    private static final int MAX_TITLE = 200;
    private static final String PUNCTUATION = " '-&.,!+():/";
    private static final JsonMapper MAPPER = new JsonMapper();

    private PlayBody() {
    }

    static String of(MusicItem item, String name, Boolean shuffle) {
        Map<String, Object> parts = new LinkedHashMap<>();
        parts.put("provider", item.provider().label());
        parts.put("type", item.type().label());
        parts.put("id", item.id());
        Map<String, Object> body = new LinkedHashMap<>();
        body.put("item", parts);
        title(name).ifPresent(title -> body.put("title", title));
        if (shuffle != null) {
            body.put("shuffle", shuffle);
        }
        String json = MAPPER.writeValueAsString(body);
        return json.substring(1, json.length() - 1);
    }

    private static Optional<String> title(String name) {
        String title = name.strip();
        boolean harmless = !title.isEmpty() && title.length() <= MAX_TITLE
            && title.chars().allMatch(each -> Character.isLetterOrDigit(each) || PUNCTUATION.indexOf(each) >= 0);
        return harmless ? Optional.of(title) : Optional.empty();
    }
}
