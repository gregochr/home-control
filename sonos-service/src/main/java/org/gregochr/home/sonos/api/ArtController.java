package org.gregochr.home.sonos.api;

import java.util.Collections;
import java.util.Comparator;
import java.util.List;
import java.util.function.BiFunction;

import jakarta.servlet.http.HttpServletRequest;
import jakarta.servlet.http.HttpServletResponse;
import org.gregochr.home.platform.web.problem.ProblemResponses;
import org.gregochr.home.sonos.art.ArtOutcome;
import org.gregochr.home.sonos.art.ArtRequest;
import org.gregochr.home.sonos.art.ArtService;
import org.springframework.core.io.InputStreamResource;
import org.springframework.core.io.buffer.DefaultDataBufferFactory;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.InvalidMediaTypeException;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.RestController;

/**
 * {@code GET /v1/rooms/{room}/art} and {@code GET /v1/favourites/{alias}/art}: the image a room is playing or a
 * favourite stands for, fetched by the service from the speaker or from an outside host, so a caller never learns a
 * speaker's address or an art host's name. The client names no URL: the reference is read from state, and every rule
 * on where it may be fetched from is below the service (ADR-0030, ADR-0032).
 *
 * <p>Every response on an art path, an error too, carries {@code Cross-Origin-Resource-Policy: same-origin},
 * {@code X-Content-Type-Options: nosniff} and {@code Content-Security-Policy: default-src 'none'; sandbox}, put there
 * by {@link ArtHeadersFilter} and, as a second layer, here. The {@code Accept} header is judged here and not by
 * Spring, so a refusal is the same problem JSON as every other.
 */
@RestController
public class ArtController {

    private static final String NO_CACHE = "no-cache";
    private static final String FAVOURITE_CACHE = "private, max-age=300";

    private final ArtService art;

    /**
     * Creates the controller.
     *
     * @param art answers art requests
     */
    public ArtController(ArtService art) {
        this.art = art;
    }

    /**
     * Returns the art of what a room plays.
     *
     * @param room the room's key
     * @param request the HTTP request
     * @param response the HTTP response, which gets the protective headers
     * @return the image, a 304, or a problem
     */
    @GetMapping("/v1/rooms/{room}/art")
    public ResponseEntity<Object> roomArt(@PathVariable String room, HttpServletRequest request,
                                          HttpServletResponse response) {
        return answer(request, response, art::room, room, NO_CACHE);
    }

    /**
     * Returns the art of a favourite.
     *
     * @param alias the favourite's key
     * @param request the HTTP request
     * @param response the HTTP response, which gets the protective headers
     * @return the image, a 304, or a problem
     */
    @GetMapping("/v1/favourites/{alias}/art")
    public ResponseEntity<Object> favouriteArt(@PathVariable String alias, HttpServletRequest request,
                                               HttpServletResponse response) {
        return answer(request, response, art::favourite, alias, FAVOURITE_CACHE);
    }

    private ResponseEntity<Object> answer(HttpServletRequest request, HttpServletResponse response,
                                          BiFunction<String, ArtRequest, ArtOutcome> find, String key,
                                          String cache) {
        ArtHeadersFilter.protect(response);
        ArtRequest asked = new ArtRequest(request.getHeader(HttpHeaders.IF_NONE_MATCH),
            accepts(Collections.list(request.getHeaders(HttpHeaders.ACCEPT))));
        return switch (find.apply(key, asked)) {
            case ArtOutcome.Served served -> ResponseEntity.ok().header(HttpHeaders.CACHE_CONTROL, cache)
                .eTag("\"" + served.artId() + "\"").contentType(MediaType.parseMediaType(served.type().mime()))
                .contentLength(served.content().remaining())
                .body(new InputStreamResource(DefaultDataBufferFactory.sharedInstance.wrap(served.content())
                    .asInputStream()));
            case ArtOutcome.NotModified modified -> ResponseEntity.status(HttpStatus.NOT_MODIFIED)
                .header(HttpHeaders.CACHE_CONTROL, cache).eTag("\"" + modified.artId() + "\"").build();
            case ArtOutcome.Failed failed -> ProblemResponses.entity(failed.problem());
        };
    }

    /**
     * What the {@code Accept} headers admit (RFC 9110, 12.5.1): everything if there are none; nothing if one is not a
     * media type. Of the ranges that match a type, the most specific decides, and a quality of 0 excludes.
     */
    private static ArtRequest.Accepts accepts(List<String> headers) {
        if (headers.isEmpty()) {
            return mediaType -> true;
        }
        List<MediaType> ranges;
        try {
            ranges = MediaType.parseMediaTypes(headers);
        } catch (InvalidMediaTypeException e) {
            return mediaType -> false;
        }
        return mediaType -> {
            MediaType wanted = MediaType.parseMediaType(mediaType);
            return ranges.stream().filter(range -> range.includes(wanted))
                .max(Comparator.comparingInt(ArtController::specificity).thenComparingDouble(
                    MediaType::getQualityValue))
                .map(range -> range.getQualityValue() > 0).orElse(false);
        };
    }

    private static int specificity(MediaType range) {
        if (range.isWildcardType()) {
            return 0;
        }
        return range.isWildcardSubtype() ? 1 : 2;
    }
}
