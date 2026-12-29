package org.gregochr.home.sonos.command;

import java.net.URI;
import java.net.URISyntaxException;
import java.util.Objects;
import java.util.Locale;

import org.gregochr.home.platform.core.text.DeviceText;
import org.gregochr.home.sonos.device.StreamTarget;
import org.gregochr.home.sonos.room.SonosProblems;

/**
 * Turns a caller's stream URL and title into the target the speaker plays. The URL is parsed strictly: an
 * {@code http} or {@code https} URL with a host, no user info, a port from 1 to 65535 if it has one, only printable
 * ASCII (so a caller must percent-encode an IRI: whitespace, control, bidi, zero-width and non-ASCII characters
 * would make malformed DIDL or SOAP) and at most {@value #MAX_URL} characters. A plain {@code http} URL becomes the
 * {@code x-rincon-mp3radio} scheme the speakers play; an {@code https} URL keeps its scheme and is never downgraded.
 */
public final class StreamUrls {

    static final int MAX_URL = 2048;
    static final int MAX_TITLE = 200;
    private static final int FIRST_PRINTABLE = 0x21;
    private static final int LAST_PRINTABLE = 0x7E;
    private static final int NO_PORT = -1;
    private static final int MIN_PORT = 1;
    private static final int MAX_PORT = 65_535;
    private static final String PLAIN = "http";
    private static final String SECURE = "https";
    private static final String RADIO = "x-rincon-mp3radio";

    private StreamUrls() {
    }

    /**
     * Builds the target.
     *
     * @param url the URL as the caller gave it
     * @param title the title the speaker should show
     * @return the target
     * @throws org.gregochr.home.platform.core.problem.CommandRejectedException 400 if the URL or the title breaks a
     *     rule
     */
    public static StreamTarget target(String url, String title) {
        URI uri = parse(url);
        String cleaned = clean(title);
        if (cleaned.isBlank()) {
            throw SonosProblems.invalid("title must not be blank");
        }
        String rest = url.substring(url.indexOf(':') + 1);
        String scheme = PLAIN.equals(uri.getScheme().toLowerCase(Locale.ROOT)) ? RADIO : SECURE;
        return new StreamTarget(scheme + ":" + rest, cleaned);
    }

    private static URI parse(String url) {
        if (url == null || url.isBlank() || url.length() > MAX_URL) {
            throw SonosProblems.invalid("url must be an http or https URL of at most " + MAX_URL + " characters");
        }
        if (url.codePoints().anyMatch(point -> point < FIRST_PRINTABLE || point > LAST_PRINTABLE)) {
            throw SonosProblems.invalid("url must be printable ASCII with no spaces; percent-encode other characters");
        }
        try {
            return checked(new URI(url));
        } catch (URISyntaxException e) {
            throw SonosProblems.invalid("url is not a valid URL");
        }
    }

    private static URI checked(URI uri) {
        String scheme = uri.getScheme() == null ? "" : uri.getScheme().toLowerCase(Locale.ROOT);
        boolean allowed = PLAIN.equals(scheme) || SECURE.equals(scheme);
        if (!allowed || uri.getHost() == null || uri.getRawUserInfo() != null) {
            throw SonosProblems.invalid("url must be an http or https URL with a host and no user info");
        }
        if (uri.getPort() != NO_PORT && (uri.getPort() < MIN_PORT || uri.getPort() > MAX_PORT)) {
            throw SonosProblems.invalid("url has a port outside 1 to 65535");
        }
        return uri;
    }

    /** A title as the speaker is given it: control and XML-illegal characters removed, cut to 200, stripped. */
    static String clean(String title) {
        StringBuilder legal = new StringBuilder();
        // Before the sanitiser, not after: removing a character can join a "$(" that it must see.
        Objects.toString(title, "").codePoints().filter(StreamUrls::xmlLegal).forEach(legal::appendCodePoint);
        return DeviceText.sanitize(legal.toString(), MAX_TITLE).strip();
    }

    private static boolean xmlLegal(int point) {
        // Tab, line feed and carriage return are control characters, which the sanitiser has already removed.
        return point >= 0x20 && point <= 0xD7FF
            || point >= 0xE000 && point <= 0xFFFD
            || point >= 0x10000 && point <= 0x10FFFF;
    }
}
