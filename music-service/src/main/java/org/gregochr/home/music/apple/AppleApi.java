package org.gregochr.home.music.apple;

import java.net.URI;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.stream.Collectors;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.platform.core.http.Exchange;
import org.gregochr.home.platform.core.json.Json;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.text.DeviceText;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Apple's public search and lookup. The host is compiled in: nothing that is asked chooses it or the path. Every call
 * carries the country, since without one Apple means the United States.
 */
final class AppleApi {

    static final String BASE = "https://itunes.apple.com";
    static final int SEARCH_LIMIT = 25;
    static final Duration TIMEOUT = Duration.ofSeconds(5);
    static final int NAME_LENGTH = 200;

    private static final Logger LOG = LoggerFactory.getLogger(AppleApi.class);
    private static final int OK = 200;
    private static final int MAX_DEPTH = 10;

    private final AppleTransport transport;
    private final String country;
    private final JsonMapper mapper = Json.mapper(HttpAppleTransport.MAX_BODY_BYTES, MAX_DEPTH);
    private final AtomicBoolean down = new AtomicBoolean();

    AppleApi(AppleTransport transport, String country) {
        this.transport = Objects.requireNonNull(transport, "transport");
        this.country = Objects.requireNonNull(country, "country");
    }

    /** Albums or tracks for some words, at most {@value #SEARCH_LIMIT}. */
    List<Found> search(MusicItem.Type type, String term) throws AppleFailure, InterruptedException {
        String entity = type == MusicItem.Type.ALBUM ? "album" : "song";
        JsonNode results = results(URI.create(BASE + "/search?term=" + URLEncoder.encode(term, StandardCharsets.UTF_8)
            + "&country=" + country + "&media=music&entity=" + entity + "&limit=" + SEARCH_LIMIT));
        List<Found> found = new ArrayList<>();
        for (JsonNode result : results) {
            read(result).filter(one -> one.item().type() == type && one.name() != null && found.size() < SEARCH_LIMIT)
                .ifPresent(found::add);
        }
        return List.copyOf(found);
    }

    /** The artists of some albums and tracks. An item Apple does not know, or names no artist for, is left out. */
    Map<MusicItem, String> lookup(List<MusicItem> items) throws AppleFailure, InterruptedException {
        String ids = items.stream().map(MusicItem::id).collect(Collectors.joining(","));
        JsonNode results = results(URI.create(BASE + "/lookup?id=" + ids + "&country=" + country));
        Map<MusicItem, String> artists = new LinkedHashMap<>();
        for (JsonNode result : results) {
            read(result).filter(one -> one.artist() != null && items.contains(one.item()))
                .ifPresent(one -> artists.put(one.item(), one.artist()));
        }
        return artists;
    }

    private JsonNode results(URI uri) throws AppleFailure, InterruptedException {
        try {
            JsonNode results = parse(transport.get(uri, TIMEOUT));
            if (down.compareAndSet(true, false)) {
                LOG.info("Apple is answering again");
            }
            return results;
        } catch (AppleFailure e) {
            throw failed(e);
        } catch (RuntimeException e) {
            // The class only: a message could hold the address, which holds what was asked.
            LOG.debug("The call to Apple failed error={}", e.getClass().getName());
            throw failed(new AppleFailure("error"));
        }
    }

    private AppleFailure failed(AppleFailure failure) {
        if (down.compareAndSet(false, true)) {
            LOG.warn("Apple is not answering reason={}", failure.getMessage());
        }
        return failure;
    }

    private JsonNode parse(Exchange exchange) throws AppleFailure {
        Exchange.Answered answered = switch (exchange) {
            case Exchange.Answered answer -> answer;
            case Exchange.TooLarge large -> throw new AppleFailure("too-large");
            case Exchange.TimedOut timeout -> throw new AppleFailure("timed-out");
            case Exchange.Failed failure -> throw new AppleFailure("unreachable");
        };
        if (answered.status() != OK) {
            throw new AppleFailure("status-" + answered.status());
        }
        JsonNode results;
        try {
            results = mapper.readTree(answered.body()).path("results");
        } catch (JacksonException e) {
            throw new AppleFailure("bad-body");
        }
        if (!results.isArray()) {
            throw new AppleFailure("bad-body");
        }
        return results;
    }

    /** An album or a song of a result, or empty if it is neither or its id is not one. */
    private static Optional<Found> read(JsonNode result) {
        String wrapper = text(result, "wrapperType");
        MusicItem.Type type;
        if ("collection".equals(wrapper)) {
            type = MusicItem.Type.ALBUM;
        } else if ("track".equals(wrapper) && "song".equals(text(result, "kind"))) {
            type = MusicItem.Type.TRACK;
        } else {
            return Optional.empty();
        }
        boolean album = type == MusicItem.Type.ALBUM;
        JsonNode id = result.path(album ? "collectionId" : "trackId");
        if (!id.isIntegralNumber() || !MusicItem.isId(MusicItem.Provider.APPLE_MUSIC, type, id.asString())) {
            return Optional.empty();
        }
        return Optional.of(new Found(new MusicItem(MusicItem.Provider.APPLE_MUSIC, type, id.asString()),
            name(result, album ? "collectionName" : "trackName"), name(result, "artistName")));
    }

    private static String name(JsonNode result, String field) {
        String clean = DeviceText.sanitize(text(result, field), NAME_LENGTH).strip();
        return clean.isEmpty() ? null : clean;
    }

    private static String text(JsonNode result, String field) {
        JsonNode value = result.path(field);
        return value.isString() ? value.stringValue() : "";
    }
}
