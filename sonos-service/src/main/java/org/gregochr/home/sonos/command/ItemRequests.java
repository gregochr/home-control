package org.gregochr.home.sonos.command;

import java.util.Optional;

import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.media.ShareLink;
import org.gregochr.home.sonos.device.ItemTarget;
import org.gregochr.home.sonos.device.Shuffle;
import org.gregochr.home.sonos.device.SpeakerItem;
import org.gregochr.home.sonos.room.SonosProblems;
import tools.jackson.databind.JsonNode;

/**
 * Reads the body of a play of a music service's item (docs/STEP-12.md section 3): an {@code item}, or a share
 * {@code link} turned into one, and an optional {@code title} and {@code shuffle}. The reasons are fixed words and
 * nothing the caller sent is repeated in a problem. A link is only read, never fetched.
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
        MusicItem music = item == null ? fromLink(link) : fromItem(item);
        String title = title(body);
        Shuffle shuffle = shuffle(body);
        // A station is called what the household's own favourite calls it, and one station has nothing to shuffle:
        // the caller's title and shuffle are checked and then ignored.
        return music.type() == MusicItem.Type.STATION ? new ItemTarget(music, "", Shuffle.LEFT_ALONE)
            : new ItemTarget(music, title, shuffle);
    }

    private static Shuffle shuffle(JsonNode body) {
        JsonNode shuffle = Validation.field(body, "shuffle");
        if (shuffle == null) {
            return Shuffle.LEFT_ALONE;
        }
        if (!shuffle.isBoolean()) {
            throw SonosProblems.invalid("shuffle must be true or false");
        }
        return shuffle.booleanValue() ? Shuffle.ON : Shuffle.OFF;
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
        MusicItem.Provider provider = text(item, "provider").flatMap(MusicItem.Provider::of)
            .filter(SpeakerItem::plays)
            .orElseThrow(() -> SonosProblems.invalid("item.provider is not one the service knows",
                "unknown-provider"));
        MusicItem.Type type = text(item, "type").flatMap(MusicItem.Type::of)
            .filter(provider::has)
            .orElseThrow(() -> SonosProblems.invalid("item.type is not one that provider has", "unknown-type"));
        String id = text(item, "id").orElse("");
        if (!MusicItem.isId(provider, type, id)) {
            throw invalidId();
        }
        return new MusicItem(provider, type, id);
    }

    private static Optional<String> text(JsonNode item, String name) {
        JsonNode value = Validation.field(item, name);
        return value != null && value.isString() ? Optional.of(value.stringValue()) : Optional.empty();
    }

    private static MusicItem fromLink(JsonNode link) {
        return Optional.of(link).filter(JsonNode::isString)
            .flatMap(value -> ShareLink.parse(value.stringValue()))
            .orElseThrow(() -> SonosProblems.invalid("link is not an Apple Music link to a playlist, album or song",
                "unsupported-link"))
            .item().orElseThrow(ItemRequests::invalidId);
    }

    private static RuntimeException invalidId() {
        return SonosProblems.invalid("The id is not one of that type", "invalid-id");
    }
}
