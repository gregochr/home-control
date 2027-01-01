package org.gregochr.home.sonos.state.model;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.http.HttpRequest;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.testing.FakeIds;

/**
 * The speakers and the network between them and the service. What happens here is what the model is told. An
 * exchange has a moment on the way out and one on the way back, at which the run may do other things.
 */
final class World {

    static final int PLAYERS = 3;
    static final int PORT = 1400;
    static final String RADIO = "x-sonosapi-stream:s0001?sid=254&flags=8224&sn=1";
    static final String CONTAINER = "x-rincon-cpcontainer:1006206cfake0001";
    static final String HTTP = "http://192.0.2.9/fake.mp3";
    static final long SECOND = 1_000_000_000L;

    enum Media { RADIO_FAV, HTTP_STREAM, QUEUE_FAV, QUEUE_OWN, EMPTY }

    /** SILENT takes the call and says nothing; CONNECT_TIMEOUT never takes the connection, and no more says why. */
    enum Mode { OK, SILENT, REFUSED, DISABLED, CONNECT_TIMEOUT }

    /** How a play of this service's ends: answered, or one of its two calls times out though the speaker took it. */
    enum Play { OK, SET_TIMED_OUT_THOUGH_TAKEN, PLAY_TIMED_OUT, REFUSED }

    /** The address of the stream this service is asked to play. */
    static final String PLAYED = "http://192.0.2.9/played.mp3";

    /** A story's events arrive as sent: which one would be repeated or misnumbered hangs on the order of the work. */
    /** Stories only: a search's read of the grouping is answered 500, and no other; and how many were. */
    boolean searchesFail;
    int searchesFailed;
    boolean undisturbed;


    /** How the next SUBSCRIBE or renewal of a service is answered. */
    enum Gena { OK, REFUSE, TIMEOUT, TIMEOUT_TWICE, UNREACHABLE, DISABLED, PRECONDITION, NEW_SID, MUTE, SHORT, LATE }

    /** What a NOTIFY says, as far as the model cares. */
    record Event(String uri, String enqueued, boolean garbled) {
    }

    static final class SpeakerSub {
        final Oracle.Svc svc;
        final String token;
        String sid;
        long seq;
        long expires;

        SpeakerSub(Oracle.Svc svc, String token, String sid) {
            this.svc = svc;
            this.token = token;
            this.sid = sid;
        }
    }

    record Notify(Oracle.Key key, SpeakerSub sub, String sid, long seq, String body, Event event) {
    }

    static final class Speaker {
        final int number;
        Mode mode = Mode.OK;
        boolean present = true;
        /** Whether the topology names it: one dropped from it may still answer for a while. */
        boolean listed = true;
        int boot = 12;
        int leader;
        boolean playing = true;
        boolean muted;
        int volume = 25;
        Media media;
        /** A stream loaded by a play of this service, over {@link #media}. */
        String playedUri;
        /** The title the speaker's load really has: this service's own play's, none where anyone else loaded it. */
        String loadedTitle;
        /** Which run of the service gave that title. */
        int loadedRun;
        String askedTitle;
        /** The address the play under way asks for. */
        String asked = PLAYED;
        Play play = Play.OK;
        final List<SpeakerSub> subs = new ArrayList<>();
        final Map<Oracle.Svc, Deque<Gena>> answers = new HashMap<>();
        int failReads;
        int failTopology;
        int failBrowse;

        Speaker(int number, Media media) {
            this.number = number;
            this.leader = number;
            this.media = media;
        }
    }

    /** What the topology last served said. */
    record Served(long stamp, Map<Integer, Integer> boots, Map<Integer, Integer> leaders) {
    }

    final List<Speaker> speakers = new ArrayList<>();
    final Deque<Notify> wire = new ArrayDeque<>();
    Oracle oracle;
    private final Loop loop;
    private final Thread thread = Thread.currentThread();
    /** A second favourite at the station's own address. */
    /** How many times the service has been started afresh. */
    int serviceRun;
    boolean twinFavourite;
    /** Whether the last list a browse answered with had the twin. */
    boolean answeredTwin;
    boolean secondFavourite = true;
    Served served;
    int sids;
    private final Wire sending;
    private final Grants grants;
    private final Soap soap;
    final List<String> log = new ArrayList<>();
    boolean logging;

    World(Loop loop, Oracle oracle, Run run, long seed) {
        this.loop = loop;
        this.oracle = oracle;
        this.sending = new Wire(this, loop, run);
        this.grants = new Grants(this, loop, run, sending);
        this.soap = new Soap(this, loop, run);
        Media[] all = Media.values();
        for (int n = 1; n <= PLAYERS; n++) {
            speakers.add(new Speaker(n, all[(int) Math.floorMod((seed >> (n * 3)) + n, (long) all.length)]));
        }
    }

    /** The service starts again: the speakers stay as they were, the model begins anew. */
    void restarted(Oracle fresh) {
        oracle = fresh;
        served = null;
        listRead = -1;
        listReadSent = -1;
        streaks.clear();
        grants.forget();
        soap.forget();
    }

    Speaker speaker(int number) {
        return speakers.get(number - 1);
    }

    void log(String line) {
        if (logging) {
            log.add(String.format("%8.1fs %s", loop.nanos() / 1e9, line));
        }
    }

    static int number(java.net.InetSocketAddress address) {
        return address.getPort() - PORT;
    }

    static java.net.InetSocketAddress address(int number) {
        return new java.net.InetSocketAddress(InetAddress.getLoopbackAddress(), PORT + number);
    }

    // ---- what a speaker is loaded with ----------------------------------------

    String uri(Speaker s) {
        if (s.leader != s.number) {
            return "x-rincon:" + FakeIds.PLAYERS.get(s.leader - 1);
        }
        return switch (s.media) {
            case RADIO_FAV -> RADIO;
            case HTTP_STREAM -> s.playedUri == null ? HTTP : s.playedUri;
            case QUEUE_FAV, QUEUE_OWN -> "x-rincon-queue:" + FakeIds.PLAYERS.get(s.number - 1) + "#0";
            case EMPTY -> "";
        };
    }

    /** A change on a service of a speaker: every subscriber is told. */
    void changed(Speaker s, Oracle.Svc svc, boolean whole) {
        sending.changed(s, svc, whole);
    }

    /** The oldest NOTIFY of the subscription the number picks arrives, is lost, or arrives unreadable. */
    void deliver(int pick, boolean lose, boolean garble) {
        sending.deliver(pick, lose, garble);
    }

    void topologyChanged() {
        speakers.forEach(s -> changed(s, Oracle.Svc.ZGT, true));
    }

    // ---- the network ------------------------------------------------------------

    static FakeHttp.Failure fail(IOException cause) {
        return new FakeHttp.Failure(cause);
    }

    static FakeHttp.Answer ok(String body) {
        return new FakeHttp.Answer(200, Map.of(), body);
    }

    FakeHttp.Answer handle(HttpRequest request) {
        Speaker s = speaker(request.uri().getPort() - PORT);
        boolean main = Thread.currentThread() == thread;
        return switch (request.method()) {
            case "SUBSCRIBE" -> request.headers().firstValue("SID").isPresent() ? grants.renew(s, request)
                : grants.subscribe(s, request);
            case "UNSUBSCRIBE" -> grants.unsubscribe(s, request);
            case "GET" -> description(s);
            default -> soap.handle(s, request, main);
        };
    }

    private FakeHttp.Answer description(Speaker s) {
        if (!s.present || s.mode != Mode.OK) {
            throw fail(new ConnectException("refused"));
        }
        return ok("<root xmlns=\"urn:schemas-upnp-org:device-1-0\"><device><UDN>uuid:"
            + FakeIds.PLAYERS.get(s.number - 1) + "</UDN><modelName>Sonos One</modelName><modelNumber>S18"
            + "</modelNumber></device></root>");
    }

    static Oracle.Svc service(HttpRequest request) {
        String path = request.uri().getPath();
        if (path.contains("AVTransport")) {
            return Oracle.Svc.AV;
        }
        if (path.contains("RenderingControl")) {
            return Oracle.Svc.RC;
        }
        return path.contains("ZoneGroupTopology") ? Oracle.Svc.ZGT : Oracle.Svc.CD;
    }

    /** How a call of a player ended, as far as its health goes. */
    enum Calls { ANSWERED, DISABLED, FAILED }

    /** The calls of each player since the last one that ended otherwise: how, and from the first to the latest. */
    record Streak(Calls how, long from, long until) {
    }

    private final Map<Integer, Streak> streaks = new HashMap<>();

    void called(int player, Mode mode) {
        Calls how = mode == Mode.SILENT || mode == Mode.REFUSED || mode == Mode.CONNECT_TIMEOUT ? Calls.FAILED
            : mode == Mode.DISABLED ? Calls.DISABLED : Calls.ANSWERED;
        Streak streak = streaks.get(player);
        streaks.put(player, new Streak(how, streak != null && streak.how() == how ? streak.from() : loop.nanos(),
            loop.nanos()));
    }

    /** Every run of calls, to be forgotten when the clocks jump: nothing was called meanwhile. */
    Map<Integer, Streak> streaks() {
        return streaks;
    }

    Streak streak(int player) {
        return streaks.get(player);
    }

    /** The stamp of the latest answer a full read of the grouping took in time. */
    long listRead = -1;
    /** When the request of the last read the service took in was sent. */
    long listReadSent = -1;

    static final String[] ROOMS = {"Lounge", "Kitchen", "Office"};

    static String roomKey(int number) {
        return ROOMS[number - 1].toLowerCase(java.util.Locale.ROOT);
    }

    /** As a household does: a group whose coordinator has gone takes the first member left as the new one. */
    void regroup() {
        Map<Integer, Integer> elected = new HashMap<>();
        for (Speaker member : speakers) {
            Speaker head = speaker(member.leader);
            if (member.present && member.listed && !(head.present && head.listed)) {
                member.leader = elected.computeIfAbsent(head.number, gone -> member.number);
            }
        }
    }
}
