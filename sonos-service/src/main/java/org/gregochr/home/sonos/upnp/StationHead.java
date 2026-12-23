package org.gregochr.home.sonos.upnp;

import java.io.IOException;
import java.io.InputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.sonos.relay.UnsuitableException;

/**
 * The bounded head of a station's answer, {@code ICY 200 OK} included.
 *
 * @param status the status
 * @param headers the headers that matter, by lower-case name; none appears twice
 */
record StationHead(int status, Map<String, String> headers) {

    private static final int OK = 200;
    private static final Pattern STATUS_LINE = Pattern.compile("(?:HTTP/1\\.[01]|ICY) ([0-9]{3})(?: .*)?");
    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,9}");
    private static final Set<String> KEPT = Set.of("content-type", "content-length", "content-encoding",
        "transfer-encoding", "icy-metaint", "location");

    static StationHead read(InputStream in) throws IOException {
        Matcher status = STATUS_LINE.matcher(line(in, OutsideResponses.STATUS_LINE_MAX));
        if (!status.matches()) {
            throw bad();
        }
        Map<String, String> headers = new HashMap<>();
        int lines = 0;
        int bytes = 0;
        for (String line = next(in); !line.isEmpty(); line = next(in)) {
            lines++;
            bytes += line.length();
            if (lines > OutsideResponses.HEADER_LINES_MAX || bytes > OutsideResponses.HEADER_BYTES_MAX) {
                throw bad();
            }
            keep(headers, line);
        }
        StationHead head = new StationHead(Integer.parseInt(status.group(1)), Map.copyOf(headers));
        head.checkPlain();
        return head;
    }

    String header(String name) {
        return headers.get(name);
    }

    /** The title interval of the audio; an answer that is not {@code 200} has no audio, so none. */
    int metadataInterval() throws IOException {
        String value = status == OK ? header("icy-metaint") : null;
        if (value == null) {
            return 0;
        }
        if (!DIGITS.matcher(value).matches()) {
            throw new UnsuitableException();
        }
        return Integer.parseInt(value);
    }

    /**
     * The body is read as it comes, so no coding of any kind is accepted. Only a {@code 200} body is ever read:
     * judging another answer's would refuse for good a station that is only busy or moved.
     */
    private void checkPlain() throws IOException {
        if (status != OK) {
            return;
        }
        for (String name : new String[] {"content-encoding", "transfer-encoding"}) {
            if (!"identity".equalsIgnoreCase(headers.getOrDefault(name, "identity"))) {
                throw new UnsuitableException();
            }
        }
        metadataInterval();
    }

    private static void keep(Map<String, String> headers, String line) throws IOException {
        int colon = line.indexOf(':');
        if (colon <= 0) {
            throw bad();
        }
        String name = line.substring(0, colon).strip().toLowerCase(Locale.ROOT);
        if (KEPT.contains(name) && headers.put(name, line.substring(colon + 1).strip()) != null) {
            throw bad();
        }
    }

    private static String next(InputStream in) throws IOException {
        return line(in, OutsideResponses.HEADER_LINE_MAX);
    }

    private static String line(InputStream in, int limit) throws IOException {
        String line = HttpLines.read(in, limit);
        if (line == null) {
            throw bad();
        }
        return line;
    }

    private static IOException bad() {
        return new IOException("Bad answer from the station");
    }

    @Override
    public String toString() {
        return "StationHead[status=" + status + "]";
    }
}
