package org.gregochr.home.admin.read;

import java.util.Objects;
import java.util.function.Predicate;

/**
 * What the Music page's search box was asked for, checked (STEP-12B section 5). The rules of {@code q} are
 * music-service's: 1 to 100 characters after trimming, no control characters, or an Apple Music share link. A search is
 * run only for a request the owner's own page (or the owner's typing) made, so that another website cannot spend
 * Apple's limit with an image or a frame: {@code Sec-Fetch-Site} must be absent, {@code same-origin} or {@code none}.
 *
 * <p>The term is the owner's private business, so {@link #toString} leaves it out.
 *
 * @param term the words or link, trimmed, as the box shows them; empty when none was sent
 * @param type {@code album} or {@code track}
 * @param refusal why no search is run, {@link Refusal#NONE} when nothing is wrong
 * @param asked whether the request carried a {@code q} at all
 */
public record MusicQuery(String term, String type, Refusal refusal, boolean asked) {

    /** The only provider that can be searched. */
    public static final String PROVIDER = "apple-music";

    /** The longest search words, in code points. A share link may be longer. */
    public static final int MAX_TERM = 100;

    private static final String ALBUM = "album";
    private static final String TRACK = "track";

    /** Why a search that was asked for is not run. */
    public enum Refusal {
        /** Nothing is wrong. */
        NONE,
        /** A provider that cannot be searched. */
        BAD_PROVIDER,
        /** A type that cannot be searched. */
        BAD_TYPE,
        /** Nothing but spaces. */
        EMPTY_TERM,
        /** Too long, or with a control character. */
        BAD_TERM,
        /** The request was made by another website's page. */
        OTHER_SITE
    }

    /**
     * Checks the parts.
     *
     * @throws NullPointerException if a part is null
     */
    public MusicQuery {
        Objects.requireNonNull(term, "term");
        Objects.requireNonNull(type, "type");
        Objects.requireNonNull(refusal, "refusal");
    }

    /**
     * Reads the parameters and the header of a request.
     *
     * @param provider the {@code provider} parameter, or null for {@code apple-music}
     * @param type the {@code type} parameter, or null for {@code album}
     * @param q the {@code q} parameter, or null when the page was only opened
     * @param fetchSite the {@code Sec-Fetch-Site} header, or null when the browser sent none
     * @param isShareLink says whether a text is a share link to an item, which may be longer than a term
     * @return what was asked for
     */
    public static MusicQuery parse(String provider, String type, String q, String fetchSite,
            Predicate<String> isShareLink) {
        String shownType = TRACK.equals(type) ? TRACK : ALBUM;
        if (q == null) {
            return new MusicQuery("", shownType, Refusal.NONE, false);
        }
        String term = q.strip();
        return new MusicQuery(term, shownType, refusal(provider, type, term, fetchSite, isShareLink), true);
    }

    /**
     * Says whether music-service is to be asked.
     *
     * @return true for a search that was asked for and has nothing wrong
     */
    public boolean searches() {
        return asked && refusal == Refusal.NONE;
    }

    private static Refusal refusal(String provider, String type, String term, String fetchSite,
            Predicate<String> isShareLink) {
        if (provider != null && !PROVIDER.equals(provider)) {
            return Refusal.BAD_PROVIDER;
        }
        if (type != null && !ALBUM.equals(type) && !TRACK.equals(type)) {
            return Refusal.BAD_TYPE;
        }
        if (term.isEmpty()) {
            return Refusal.EMPTY_TERM;
        }
        if (!isShareLink.test(term) && (term.codePointCount(0, term.length()) > MAX_TERM
                || term.codePoints().anyMatch(Character::isISOControl))) {
            return Refusal.BAD_TERM;
        }
        return ownRequest(fetchSite) ? Refusal.NONE : Refusal.OTHER_SITE;
    }

    private static boolean ownRequest(String fetchSite) {
        return fetchSite == null || "same-origin".equals(fetchSite) || "none".equals(fetchSite);
    }

    @Override
    public String toString() {
        return "MusicQuery[" + type + ", " + refusal + "]";
    }
}
