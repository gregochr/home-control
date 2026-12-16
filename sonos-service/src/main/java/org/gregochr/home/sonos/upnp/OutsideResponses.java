package org.gregochr.home.sonos.upnp;

import java.io.ByteArrayOutputStream;
import java.io.EOFException;
import java.io.IOException;
import java.io.InputStream;
import java.util.HashSet;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

import org.gregochr.home.sonos.device.ArtRefusal;
import org.gregochr.home.sonos.device.ArtResult;
import org.gregochr.home.sonos.device.Fetched;

/**
 * Reads one HTTP/1.1 response from an outside host with hard bounds (ADR-0032), and turns it into an
 * {@link ArtResult}. Nothing here is lenient: the status line is at most 1 KiB; at most 64 header lines of at most
 * 8 KiB each and 32 KiB in all; at most 4 interim (1xx) responses are skipped; a folded header, a header without a
 * colon, a control character, a duplicate {@code Content-Length}, {@code Content-Type}, {@code Transfer-Encoding}
 * or {@code Content-Encoding}, a {@code Content-Length} with a {@code Transfer-Encoding}, a
 * {@code Transfer-Encoding} other than {@code chunked} and a {@code Content-Encoding} other than {@code identity}
 * are all refused. Only a 200 has its body read; a 3xx's body is never read. A 301, 302, 303, 307 or 308 with exactly
 * one {@code Location} is {@link Fetched.Moved}, for the art layer to check and follow once (ADR-0034); any other
 * 3xx, a missing {@code Location} or a second one is refused as a redirect. A body is at most the cap,
 * declared or read: over it is too large, never a truncated image. A body that ends before its length, and a chunked
 * body without its final chunk, are an {@link EOFException}, never art.
 *
 * <p>It logs nothing and keeps nothing of what the host said but the image.
 */
final class OutsideResponses {

    static final int STATUS_LINE_MAX = 1_024;
    static final int HEADER_LINE_MAX = 8_192;
    static final int HEADER_LINES_MAX = 64;
    static final int HEADER_BYTES_MAX = 32_768;
    static final int INTERIM_MAX = 4;

    private static final Pattern STATUS = Pattern.compile("HTTP/1\\.[01] ([0-9]{3})(?: .*)?");
    private static final Pattern DIGITS = Pattern.compile("[0-9]{1,18}");
    private static final Pattern HEX = Pattern.compile("[0-9a-fA-F]{1,8}");
    private static final Pattern TOKEN = Pattern.compile("[!#$%&'*+.^_`|~0-9A-Za-z-]+");
    private static final Set<String> COUNTED = Set.of("content-length", "transfer-encoding", "content-type",
        "content-encoding");
    private static final int CHUNK_LINE_MAX = 16;
    private static final int FIRST_INTERIM = 100;
    private static final int FIRST_FINAL = 200;
    private static final int FIRST_REDIRECT = 300;
    private static final int FIRST_CLIENT_ERROR = 400;
    private static final int FIRST_SERVER_ERROR = 500;
    private static final int LAST_SERVER_ERROR = 599;
    private static final Set<Integer> FOLLOWED = Set.of(301, 302, 303, 307, 308);
    private static final int HEX_RADIX = 16;
    private static final int OK = 200;
    private static final int SPACE = 0x20;
    private static final int DELETE = 0x7F;
    private static final int CARRIAGE_RETURN = '\r';
    private static final int LINE_FEED = '\n';
    private static final int CHUNK_BUFFER = 8_192;

    /** What the headers said that matters; everything else is dropped. */
    private record Headers(Long contentLength, boolean chunked, String contentType, String location,
                          boolean repeatedLocation) {
    }

    /** A rule refused the answer. It has no stack trace and carries no text from the host. */
    private static final class Refusal extends Exception {

        private static final long serialVersionUID = 1L;

        private final transient ArtRefusal reason;

        Refusal(ArtRefusal reason) {
            super(null, null, false, false);
            this.reason = reason;
        }
    }

    private final InputStream in;
    private final long maxBody;

    private OutsideResponses(InputStream in, long maxBody) {
        this.in = in;
        this.maxBody = maxBody;
    }

    /**
     * Reads a response.
     *
     * @param in the stream, already bounded in time by its owner
     * @param maxBody the most body bytes accepted
     * @return what the answer means: a result, or a redirect to check
     * @throws IOException if the stream fails or the answer is cut short
     */
    static Fetched read(InputStream in, long maxBody) throws IOException {
        try {
            return new OutsideResponses(in, maxBody).response();
        } catch (Refusal refusal) {
            return done(new ArtResult.Refused(refusal.reason));
        }
    }

    private static Fetched done(ArtResult result) {
        return new Fetched.Done(result);
    }

    private Fetched response() throws IOException, Refusal {
        int status = 0;
        Headers headers = null;
        for (int interim = 0; interim <= INTERIM_MAX; interim++) {
            status = status(line(STATUS_LINE_MAX));
            headers = headers();
            if (status < FIRST_INTERIM || status >= FIRST_FINAL) {
                break;
            }
        }
        if (status < FIRST_FINAL) {
            throw new Refusal(ArtRefusal.BAD_RESPONSE);
        }
        if (status != OK) {
            return nonImage(status, headers);
        }
        return done(body(headers));
    }

    private static Fetched nonImage(int status, Headers headers) {
        if (status >= FIRST_REDIRECT && status < FIRST_CLIENT_ERROR) {
            boolean followed = FOLLOWED.contains(status) && headers.location() != null && !headers.repeatedLocation();
            return followed ? new Fetched.Moved(headers.location()) : done(new ArtResult.Refused(ArtRefusal.REDIRECT));
        }
        if (status >= FIRST_CLIENT_ERROR && status < FIRST_SERVER_ERROR) {
            return done(new ArtResult.NotFound());
        }
        return done(status <= LAST_SERVER_ERROR && status >= FIRST_SERVER_ERROR ? new ArtResult.SpeakerError()
            : new ArtResult.Refused(ArtRefusal.BAD_RESPONSE));
    }

    private static int status(String line) throws Refusal {
        Matcher matcher = STATUS.matcher(line);
        if (!matcher.matches()) {
            throw new Refusal(ArtRefusal.BAD_RESPONSE);
        }
        return Integer.parseInt(matcher.group(1));
    }

    private Headers headers() throws IOException, Refusal {
        Block block = new Block();
        for (String line = line(HEADER_LINE_MAX); !line.isEmpty(); line = line(HEADER_LINE_MAX)) {
            block.add(line);
        }
        return block.finish();
    }

    /** The header lines of one response as they arrive: counted, bounded, and the four that matter kept. */
    private static final class Block {

        private final Set<String> seen = new HashSet<>();
        private String location;
        private boolean repeatedLocation;
        private Long length;
        private boolean chunked;
        private String type;
        private int lines;
        private int bytes;

        void add(String line) throws Refusal {
            lines++;
            bytes += line.length();
            if (lines > HEADER_LINES_MAX || bytes > HEADER_BYTES_MAX) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            int colon = line.indexOf(':');
            String name = colon <= 0 ? "" : line.substring(0, colon);
            if (!TOKEN.matcher(name).matches()) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            String value = line.substring(colon + 1).strip();
            checkCharacters(value);
            String key = name.toLowerCase(Locale.ROOT);
            if (COUNTED.contains(key) && !seen.add(key)) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            keep(key, value);
        }

        private void keep(String key, String value) throws Refusal {
            switch (key) {
                case "content-length" -> length = length(value);
                case "transfer-encoding" -> chunked = chunked(value);
                case "content-type" -> type = value;
                case "content-encoding" -> identity(value);
                case "location" -> location(value);
                default -> {
                    // Every other header is ignored.
                }
            }
        }

        Headers finish() throws Refusal {
            if (length != null && chunked) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            return new Headers(length, chunked, type, location, repeatedLocation);
        }

        /** A second {@code Location} is remembered, never chosen between; it matters only to a redirect. */
        private void location(String value) {
            repeatedLocation |= location != null;
            location = value;
        }
    }

    private static Long length(String value) throws Refusal {
        if (!DIGITS.matcher(value).matches()) {
            throw new Refusal(ArtRefusal.BAD_RESPONSE);
        }
        return Long.parseLong(value);
    }

    private static boolean chunked(String value) throws Refusal {
        if (!"chunked".equalsIgnoreCase(value)) {
            throw new Refusal(ArtRefusal.BAD_RESPONSE);
        }
        return true;
    }

    private static void identity(String value) throws Refusal {
        if (!"identity".equalsIgnoreCase(value)) {
            throw new Refusal(ArtRefusal.BAD_RESPONSE);
        }
    }

    private static void checkCharacters(String value) throws Refusal {
        for (int at = 0; at < value.length(); at++) {
            char character = value.charAt(at);
            if (character < SPACE && character != '\t' || character == DELETE) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
        }
    }

    private ArtResult body(Headers headers) throws IOException, Refusal {
        byte[] bytes;
        if (headers.chunked()) {
            bytes = chunked();
        } else if (headers.contentLength() != null) {
            if (headers.contentLength() > maxBody) {
                return new ArtResult.Refused(ArtRefusal.TOO_LARGE);
            }
            bytes = exactly(headers.contentLength().intValue());
        } else {
            bytes = untilClose();
        }
        return bytes.length > maxBody ? new ArtResult.Refused(ArtRefusal.TOO_LARGE)
            : ImageChecks.image(headers.contentType(), bytes);
    }

    private byte[] exactly(int length) throws IOException {
        byte[] bytes = in.readNBytes(length);
        if (bytes.length < length) {
            throw new EOFException("Body shorter than its length");
        }
        return bytes;
    }

    private byte[] untilClose() throws IOException {
        // One byte over the cap is enough to know it is too large; the caller turns that into TOO_LARGE.
        return in.readNBytes((int) maxBody + 1);
    }

    private byte[] chunked() throws IOException, Refusal {
        ByteArrayOutputStream body = new ByteArrayOutputStream();
        while (true) {
            String size = line(CHUNK_LINE_MAX);
            if (!HEX.matcher(size).matches()) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            long chunk = Long.parseLong(size, HEX_RADIX);
            if (chunk == 0) {
                trailers();
                return body.toByteArray();
            }
            if (body.size() + chunk > maxBody) {
                throw new Refusal(ArtRefusal.TOO_LARGE);
            }
            copy(body, (int) chunk);
            if (!line(0).isEmpty()) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
        }
    }

    private void copy(ByteArrayOutputStream to, int length) throws IOException {
        int left = length;
        while (left > 0) {
            byte[] part = in.readNBytes(Math.min(left, CHUNK_BUFFER));
            if (part.length == 0) {
                throw new EOFException("Chunk cut short");
            }
            to.write(part);
            left -= part.length;
        }
    }

    private void trailers() throws IOException, Refusal {
        int lines = 0;
        int bytes = 0;
        for (String line = line(HEADER_LINE_MAX); !line.isEmpty(); line = line(HEADER_LINE_MAX)) {
            lines++;
            bytes += line.length();
            if (lines > HEADER_LINES_MAX || bytes > HEADER_BYTES_MAX || line.charAt(0) == ' '
                || line.charAt(0) == '\t') {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
        }
    }

    /**
     * Reads one line ending in CRLF. A bare LF, a line longer than the limit and a leading space or tab (a folded
     * header) are refused; the end of the stream first is an {@link EOFException}.
     */
    private String line(int limit) throws IOException, Refusal {
        StringBuilder line = new StringBuilder();
        while (true) {
            int next = in.read();
            if (next < 0) {
                throw new EOFException("Answer cut short");
            }
            if (next == LINE_FEED) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            if (next == CARRIAGE_RETURN) {
                int after = in.read();
                if (after < 0) {
                    throw new EOFException("Answer cut short");
                }
                if (after != LINE_FEED) {
                    throw new Refusal(ArtRefusal.BAD_RESPONSE);
                }
                return line.toString();
            }
            if (line.length() >= limit) {
                throw new Refusal(ArtRefusal.BAD_RESPONSE);
            }
            line.append((char) next);
        }
    }
}
