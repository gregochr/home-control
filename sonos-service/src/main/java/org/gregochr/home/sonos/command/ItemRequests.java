package org.gregochr.home.sonos.command;

import java.util.Optional;
import java.util.stream.Stream;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.media.ShareLink;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.room.SonosProblems;
import tools.jackson.databind.JsonNode;

/**
 * Reads the body of a play of a music service's item (docs/STEP-12.md section 3): an {@code item}, or a share
 * {@code link} turned into one, and an optional {@code title}. The reasons are fixed words and nothing the caller sent
 * is repeated in a problem. A link is only read, never fetched.
 */
final class ItemRequests {

    private ItemRequests() {
    }

    static ItemTarget target(JsonNode body) {
        JsonNode item = Validation.field(body, "item");
        JsonNode link = Validation.field(body, "link");
        if ((item == null) == (link == null)) {
            throw SonosProblems.invalid("The body must have either item or link, and not both");
        }
        return new ItemTarget(item == null ? fromLink(link) : fromItem(item), title(body));
    }

    private static String title(JsonNode body) {
        JsonNode title = Validation.field(body, "title");
        if (title == null) {
            return "";
        }
        if (!title.isString()) {
            throw SonosProblems.invalid("title must be a string");
        }
        String cleaned = StreamUrls.clean(title.stringValue());
        if (cleaned.isBlank()) {
            throw SonosProblems.invalid("title must not be blank");
        }
        return cleaned;
    }

    private static MusicItem fromItem(JsonNode item) {
        if (!item.isObject()) {
            throw SonosProblems.invalid("item must be an object with provider, type and id");
        }
        MusicItem.Provider provider = text(item, "provider")
            .flatMap(name -> Stream.of(MusicItem.Provider.values()).filter(one -> one.label().equals(name))
                .findFirst())
            .orElseThrow(() -> SonosProblems.invalid("item.provider is not one the service knows",
                "unknown-provider"));
        MusicItem.Type type = text(item, "type")
            .flatMap(name -> Stream.of(MusicItem.Type.values()).filter(one -> one.label().equals(name)).findFirst())
            .orElseThrow(() -> SonosProblems.invalid("item.type must be playlist, album or track", "unknown-type"));
        return checked(provider, type, text(item, "id").orElse(""));
    }

    private static Optional<String> text(JsonNode item, String name) {
        JsonNode value = Validation.field(item, name);
        return value != null && value.isString() ? Optional.of(value.stringValue()) : Optional.empty();
    }

    private static MusicItem checked(MusicItem.Provider provider, MusicItem.Type type, String id) {
        if (!MusicItem.isId(type, id)) {
            throw SonosProblems.invalid("The id is not one of that type", "invalid-id");
        }
        return new MusicItem(provider, type, id);
    }

    private static MusicItem fromLink(JsonNode link) {
        ShareLink found = Optional.of(link).filter(JsonNode::isString)
            .flatMap(value -> ShareLink.parse(value.stringValue()))
            .orElseThrow(() -> SonosProblems.invalid("link is not an Apple Music link to a playlist, album or song",
                "unsupported-link"));
        return checked(found.provider(), found.type(), found.id());
    }
}
