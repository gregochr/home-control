package org.gregochr.home.sonos.upnp.link;

import java.net.InetAddress;
import java.util.Collection;
import java.util.Map;
import java.util.Optional;
import java.util.function.Function;
import java.util.regex.Pattern;

/**
 * The checks a NOTIFY must pass, in the order PLAN 5.8 and STEP-4 fix, as a pure function of the method, path,
 * headers, remote address, the known players and the subscriptions. The permit (503) is taken by the listener
 * before it reads anything else, and the 5 s limit on the request is the JDK's; everything else is here, so every
 * address case can be tested on synthetic addresses without a socket.
 *
 * <p>The order: method {@code NOTIFY} (405); path {@code /notify/<32 hex>} (404); {@code Host} exactly the advertise
 * address and port (403); the remote address is a known player's host (403); {@code NT: upnp:event}, {@code NTS:
 * upnp:propchange} and a numeric {@code SEQ} (400); the token is known (412); the {@code SID} is the subscription's,
 * or the subscription is being made or renewed (412); the remote address is that subscription's player (403); the
 * {@code Content-Length} is a number within the cap (400, 413). A 413 carries the verified subscription, because a
 * lost event on a verified subscription is a gap.
 */
final class NotifyChecks {

    /** The parts of a request the checks read. Header names are lower case. */
    record Request(String method, String path, Map<String, String> headers, InetAddress remote) {

        /**
         * Copies the headers.
         *
         * @throws NullPointerException if a part is null
         */
        Request {
            headers = Map.copyOf(headers);
        }

        String header(String name) {
            return headers.get(name);
        }
    }

    /**
     * The verdict.
     *
     * @param status the HTTP status to answer with
     * @param token the callback token, when the path was well-formed
     * @param verified the subscription, once the token, SID and address checks have passed
     * @param sid the {@code SID} header, on a 200
     * @param seq the {@code SEQ} header, on a 200
     */
    record Decision(int status, String token, TokenInfo verified, String sid, long seq) {

        /**
         * Whether the NOTIFY passed every check.
         *
         * @return true for a 200
         */
        boolean accepted() {
            return status == STATUS_OK;
        }
    }

    static final int STATUS_OK = 200;
    private static final int BAD_REQUEST = 400;
    private static final int FORBIDDEN = 403;
    private static final int NOT_FOUND = 404;
    private static final int METHOD_NOT_ALLOWED = 405;
    private static final int PRECONDITION_FAILED = 412;
    private static final int TOO_LARGE = 413;
    private static final String PATH_PREFIX = "/notify/";
    private static final Pattern TOKEN = Pattern.compile("[0-9a-f]{32}");
    private static final Pattern NUMBER = Pattern.compile("\\d{1,10}");
    private static final long MAX_SEQ = 4_294_967_295L;

    private NotifyChecks() {
    }

    /**
     * Runs the checks.
     *
     * @param request the request
     * @param expectedHost the exact {@code Host} value: {@code <advertise-ip>:<event-port>}, or empty while eventing
     *     is off (every request is then refused at the {@code Host} check)
     * @param playerHosts the addresses of the visible players
     * @param tokens finds the subscription a token belongs to
     * @param maxBody the largest {@code Content-Length} accepted
     * @return the verdict
     */
    static Decision check(Request request, Optional<String> expectedHost, Collection<InetAddress> playerHosts,
                          Function<String, Optional<TokenInfo>> tokens, long maxBody) {
        if (!"NOTIFY".equals(request.method())) {
            return reject(METHOD_NOT_ALLOWED);
        }
        String token = tokenOf(request.path());
        if (token == null) {
            return reject(NOT_FOUND);
        }
        if (expectedHost.isEmpty() || !expectedHost.get().equals(request.header("host"))
            || !playerHosts.contains(request.remote())) {
            return new Decision(FORBIDDEN, token, null, null, 0);
        }
        long seq = sequence(request);
        if (seq < 0 || !"upnp:event".equals(request.header("nt"))
            || !"upnp:propchange".equals(request.header("nts"))) {
            return new Decision(BAD_REQUEST, token, null, null, 0);
        }
        return subscription(request, token, seq, tokens.apply(token), maxBody);
    }

    private static Decision subscription(Request request, String token, long seq, Optional<TokenInfo> found,
                                         long maxBody) {
        String sid = request.header("sid");
        if (found.isEmpty() || sid == null || !found.get().pending() && !sid.equals(found.get().sid())) {
            return new Decision(PRECONDITION_FAILED, token, null, null, 0);
        }
        TokenInfo info = found.get();
        if (!request.remote().equals(info.address().getAddress())) {
            return new Decision(FORBIDDEN, token, null, null, 0);
        }
        String length = request.header("content-length");
        if (length != null && !NUMBER.matcher(length).matches()) {
            return new Decision(BAD_REQUEST, token, info, null, 0);
        }
        if (length != null && Long.parseLong(length) > maxBody) {
            return new Decision(TOO_LARGE, token, info, null, 0);
        }
        return new Decision(STATUS_OK, token, info, sid, seq);
    }

    private static Decision reject(int status) {
        return new Decision(status, null, null, null, 0);
    }

    private static String tokenOf(String path) {
        if (!path.startsWith(PATH_PREFIX)) {
            return null;
        }
        String token = path.substring(PATH_PREFIX.length());
        return TOKEN.matcher(token).matches() ? token : null;
    }

    /** The {@code SEQ} header, or -1 if it is missing or not a number from 0 to 4294967295. */
    private static long sequence(Request request) {
        String text = request.header("seq");
        if (text == null || !NUMBER.matcher(text).matches()) {
            return -1;
        }
        long seq = Long.parseLong(text);
        return seq <= MAX_SEQ ? seq : -1;
    }
}
