package org.gregochr.home.music.api;

import java.util.List;
import java.util.Map;
import java.util.Optional;

import org.gregochr.home.music.provider.Found;
import org.gregochr.home.music.provider.Searcher;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.media.MusicItem;
import org.gregochr.home.platform.core.media.ShareLink;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.web.filter.ClientIdFilter;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/search}: Apple's albums and tracks. It needs a valid {@code X-Client-Id}, as the event stream does: a
 * custom header makes a browser send a preflight, which is refused, so a web page in a LAN browser cannot spend
 * Apple's limit. Nothing of the term is in a log or a problem.
 */
@RestController
public class SearchController {

    static final int MAX_TERM = 100;

    private final Searcher searcher;

    /**
     * Creates the controller.
     *
     * @param searcher searches
     */
    public SearchController(Searcher searcher) {
        this.searcher = searcher;
    }

    /**
     * Searches, or answers a share link with its item.
     *
     * @param clientId the caller's {@code X-Client-Id}
     * @param provider {@code apple-music}
     * @param type {@code album} or {@code track}; not used for a share link
     * @param q 1 to 100 characters, or a share link
     * @return the answers
     * @throws CommandRejectedException 400 for a bad request, 503 {@code busy} or {@code source-unavailable}
     */
    @GetMapping("/v1/search")
    public SearchBody search(@RequestHeader(ClientIdFilter.HEADER) String clientId, @RequestParam String provider,
            @RequestParam String type, @RequestParam String q) {
        if (!ResourceKey.isValid(clientId)) {
            throw invalid("Send a valid X-Client-Id");
        }
        if (!MusicItem.Provider.APPLE_MUSIC.label().equals(provider)) {
            throw invalid("Only apple-music can be searched");
        }
        MusicItem.Type wanted = MusicItem.Type.of(type)
            .filter(found -> found == MusicItem.Type.ALBUM || found == MusicItem.Type.TRACK)
            .orElseThrow(() -> invalid("type must be album or track"));
        String term = q.strip();
        Optional<MusicItem> link = ShareLink.parse(term).flatMap(ShareLink::item);
        if (link.isPresent()) {
            searcher.requireAvailable();
            return SearchBody.of(List.of(new Found(link.get(), null, null)));
        }
        if (term.isEmpty() || term.codePointCount(0, term.length()) > MAX_TERM
                || term.codePoints().anyMatch(Character::isISOControl)) {
            throw invalid("q must be 1 to 100 characters with no control characters");
        }
        return SearchBody.of(searcher.search(wanted, term));
    }

    private static CommandRejectedException invalid(String detail) {
        return new CommandRejectedException(new Problem(ProblemType.INVALID_REQUEST, "Invalid request", detail,
            Map.of()));
    }
}
