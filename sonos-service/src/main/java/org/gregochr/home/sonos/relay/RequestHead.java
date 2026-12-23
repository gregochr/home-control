package org.gregochr.home.sonos.relay;

import java.io.ByteArrayOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.nio.charset.StandardCharsets;
import java.util.Optional;

/**
 * The part of a listener's request the relay looks at.
 *
 * @param method the request method
 * @param path the path without any query
 * @param wantsTitles whether {@code Icy-MetaData: 1} was sent
 */
record RequestHead(String method, String path, boolean wantsTitles) {

    /** The most bytes of a request head. */
    static final int MOST = 8_192;

    private static final String END = "\r\n\r\n";
    private static final int PARTS = 3;

    /** Reads a head; empty if it is too long, cut short or not HTTP/1. */
    static Optional<RequestHead> read(InputStream in) throws IOException {
        ByteArrayOutputStream bytes = new ByteArrayOutputStream();
        int matched = 0;
        while (matched < END.length()) {
            int next = in.read();
            if (next < 0 || bytes.size() >= MOST) {
                return Optional.empty();
            }
            bytes.write(next);
            if (next == END.charAt(matched)) {
                matched++;
            } else {
                matched = next == '\r' ? 1 : 0;
            }
        }
        return parse(bytes.toString(StandardCharsets.ISO_8859_1));
    }

    private static Optional<RequestHead> parse(String head) {
        String[] lines = head.split("\r\n");
        String[] first = lines.length == 0 ? new String[0] : lines[0].split(" ");
        if (first.length != PARTS || !first[2].startsWith("HTTP/1.")) {
            return Optional.empty();
        }
        boolean titles = false;
        for (int at = 1; at < lines.length; at++) {
            int colon = lines[at].indexOf(':');
            if (colon > 0 && "icy-metadata".equalsIgnoreCase(lines[at].substring(0, colon))) {
                titles = "1".equals(lines[at].substring(colon + 1).strip());
            }
        }
        int query = first[1].indexOf('?');
        return Optional.of(new RequestHead(first[0], query < 0 ? first[1] : first[1].substring(0, query), titles));
    }
}
