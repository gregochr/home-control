package org.gregochr.home.sonos.state.model;

import java.io.IOException;
import java.net.ConnectException;
import java.net.InetAddress;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.testing.SoapAnswers;

/**
 * The speakers and the network between them and the service. What happens here is what the model is told. An
 * exchange has a moment on the way out and one on the way back, at which the run may do other things.
 */
final class World {

    static final int PLAYERS = 3;
    private static final int PORT = 1400;
    private static final String RADIO = "x-sonosapi-stream:s0001?sid=254&flags=8224&sn=1";
    private static final String CONTAINER = "x-rincon-cpcontainer:1006206cfake0001";
    private static final String HTTP = "http://192.0.2.9/fake.mp3";
    private static final long SECOND = 1_000_000_000L;

    enum Media { RADIO_FAV, HTTP_STREAM, QUEUE_FAV, QUEUE_OWN, EMPTY }

    enum Mode { OK, SILENT, REFUSED, DISABLED }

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
    private final Run run;
    private final Thread thread = Thread.currentThread();
    boolean secondFavourite = true;
    Served served;
    private int sids;
    private final Map<Oracle.Key, Oracle.Read> reading = new HashMap<>();
    private final Map<Oracle.Key, Integer> renewTimeouts = new HashMap<>();
    final List<String> log = new ArrayList<>();
    boolean logging;

    World(Loop loop, Oracle oracle, Run run, long seed) {
        this.loop = loop;
        this.oracle = oracle;
        this.run = run;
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
        reading.clear();
        renewTimeouts.clear();
        broken.clear();
        lastMedia.clear();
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
            case HTTP_STREAM -> HTTP;
            case QUEUE_FAV, QUEUE_OWN -> "x-rincon-queue:" + FakeIds.PLAYERS.get(s.number - 1) + "#0";
            case EMPTY -> "";
        };
    }

    private String enqueued(Speaker s) {
        return s.leader == s.number && s.media == Media.QUEUE_FAV ? CONTAINER : "";
    }

    private static String didl(String title) {
        return "<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\"><item id=\"-1\" parentID=\"-1\" "
            + "restricted=\"true\"><dc:title>" + title + "</dc:title><upnp:albumArtURI>/getaa?s=1&amp;u=a"
            + "</upnp:albumArtURI><upnp:class>object.item.audioItem.musicTrack</upnp:class></item></DIDL-Lite>";
    }

    // ---- NOTIFY ---------------------------------------------------------------

    private static String variable(String name, String value) {
        return "<" + name + " val=\"" + SoapAnswers.attribute(value) + "\"/>";
    }

    private static String lastChange(String namespace, String variables) {
        String inner = "<Event xmlns=\"urn:schemas-upnp-org:metadata-1-0/" + namespace + "/\"><InstanceID val=\"0\">"
            + variables + "</InstanceID></Event>";
        return property("LastChange", inner);
    }

    private static String property(String name, String text) {
        return "<e:propertyset xmlns:e=\"urn:schemas-upnp-org:event-1-0\"><e:property><" + name + ">"
            + SoapAnswers.escape(text) + "</" + name + "></e:property></e:propertyset>";
    }

    /** Queues one NOTIFY of a subscription; {@code whole} says everything, else only the small change. */
    private void notify(Speaker s, SpeakerSub sub, boolean whole) {
        if (sub.expires < loop.nanos()) {
            return;
        }
        // the first event of a subscription says everything, whatever prompted it
        whole |= sub.seq == 0;
        Event event = new Event(null, null, false);
        String body = switch (sub.svc) {
            case AV -> {
                StringBuilder v = new StringBuilder(variable("TransportState",
                    s.playing ? "PLAYING" : "PAUSED_PLAYBACK"));
                if (whole) {
                    v.append(variable("AVTransportURI", uri(s))).append(variable("CurrentTrackURI", HTTP))
                        .append(variable("CurrentTrackMetaData", didl("Track")))
                        .append(variable("AVTransportURIMetaData", didl("Station")))
                        .append(variable("EnqueuedTransportURI", enqueued(s)));
                    event = new Event(uri(s), enqueued(s), false);
                }
                yield lastChange("AVT", v.toString());
            }
            case RC -> lastChange("RCS", "<Volume channel=\"Master\" val=\"" + s.volume + "\"/>"
                + "<Mute channel=\"Master\" val=\"" + (s.muted ? 1 : 0) + "\"/>"
                + (whole ? "<OutputFixed val=\"0\"/>" : ""));
            case ZGT -> property("ZoneGroupState", "<ZoneGroupState/>");
            case CD -> property("ContainerUpdateIDs", "FV:2," + (sids + 1));
        };
        wire.add(new Notify(new Oracle.Key(s.number, sub.svc), sub, sub.sid, sub.seq, body, event));
        sub.seq = sub.seq == 4_294_967_295L ? 1 : sub.seq + 1;
    }

    /** A change on a service of a speaker: every subscriber is told. */
    void changed(Speaker s, Oracle.Svc svc, boolean whole) {
        // a player that refuses its API's calls still sends its events
        if (!s.present) {
            return;
        }
        // one that cannot be called may still send; where it does not, its SEQ goes on all the same
        if ((s.mode == Mode.REFUSED || s.mode == Mode.SILENT) && !stillSends(s)) {
            s.subs.stream().filter(sub -> sub.svc == svc && sub.seq > 0).forEach(sub -> sub.seq++);
            return;
        }
        for (SpeakerSub sub : s.subs) {
            if (sub.svc == svc) {
                notify(s, sub, whole);
            }
        }
    }

    private boolean stillSends(Speaker s) {
        return (loop.nanos() / Duration.ofMinutes(10).toNanos() + s.number) % 2 == 0;
    }

    void topologyChanged() {
        speakers.forEach(s -> changed(s, Oracle.Svc.ZGT, true));
    }

    /** The oldest NOTIFY of the subscription the number picks arrives, is lost, or arrives unreadable. */
    void deliver(int pick, boolean lose, boolean garble) {
        if (wire.isEmpty()) {
            return;
        }
        List<SpeakerSub> waiting = wire.stream().map(Notify::sub).distinct().toList();
        SpeakerSub sub = waiting.get(Math.floorMod(pick, waiting.size()));
        Notify next = wire.stream().filter(n -> n.sub() == sub).findFirst().orElseThrow();
        wire.remove(next);
        if (Math.floorMod(pick, 23) == 7) {
            // it comes again later, by then a duplicate and, behind others, an old one
            wire.add(next);
        }
        if (Math.floorMod(pick, 97) == 11) {
            // near the end of the count: the next is a gap, and the one after it the wrap to 1, which is none
            next.sub().seq = 4_294_967_295L;
        }
        Speaker s = speaker(next.key().player());
        // one already on its way arrives however the player answers calls: only one gone from the network sends none
        if (lose || !s.present) {
            log("NOTIFY lost " + next.key() + " seq " + next.seq());
            return;
        }
        log("NOTIFY " + next.key() + " " + next.sid() + " seq " + next.seq() + (garble ? " garbled" : ""));
        Event event = garble ? new Event(null, null, true) : next.event();
        oracle.notified(next.key(), sub.token, next.sid(), next.seq(), event);
        run.service.seams.deliver(sub.token, next.sid(), next.seq(), garble ? "<e:propertyset" : next.body());
    }

    // ---- the network ------------------------------------------------------------

    private static final StackWalker STACK = StackWalker.getInstance();

    private static String caller() {
        return STACK.walk(frames -> frames.map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1))
            .map(n -> n.contains("$") ? n.substring(0, n.indexOf('$')) : n)
            .filter(n -> n.equals("FullReads") || n.equals("SpeakerCheck") || n.equals("FavouritesCache"))
            .findFirst().orElse(""));
    }

    private static FakeHttp.Failure fail(IOException cause) {
        return new FakeHttp.Failure(cause);
    }

    private static FakeHttp.Answer ok(String body) {
        return new FakeHttp.Answer(200, Map.of(), body);
    }

    FakeHttp.Answer handle(HttpRequest request) {
        Speaker s = speaker(request.uri().getPort() - PORT);
        boolean main = Thread.currentThread() == thread;
        return switch (request.method()) {
            case "SUBSCRIBE" -> request.headers().firstValue("SID").isPresent() ? renew(s, request) : subscribe(s,
                request);
            case "UNSUBSCRIBE" -> unsubscribe(s, request);
            case "GET" -> description(s);
            default -> soap(s, request, main);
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

    private static Oracle.Svc service(HttpRequest request) {
        String path = request.uri().getPath();
        if (path.contains("AVTransport")) {
            return Oracle.Svc.AV;
        }
        if (path.contains("RenderingControl")) {
            return Oracle.Svc.RC;
        }
        return path.contains("ZoneGroupTopology") ? Oracle.Svc.ZGT : Oracle.Svc.CD;
    }

    private Gena answerFor(Speaker s, Oracle.Svc svc) {
        if (!s.present) {
            return Gena.UNREACHABLE;
        }
        return switch (s.mode) {
            case SILENT -> Gena.TIMEOUT;
            case REFUSED -> Gena.UNREACHABLE;
            case DISABLED -> Gena.DISABLED;
            case OK -> {
                Deque<Gena> queued = s.answers.get(svc);
                yield queued == null || queued.isEmpty() ? Gena.OK : queued.poll();
            }
        };
    }

    private FakeHttp.Answer subscribe(Speaker s, HttpRequest request) {
        Oracle.Svc svc = service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String callback = request.headers().firstValue("CALLBACK").orElseThrow();
        String token = callback.substring(callback.indexOf("/notify/") + "/notify/".length(), callback.length() - 1);
        // it subscribes only where it holds none, so whatever stood for this source is gone; one whose entry was
        // dropped before it got here says nothing of the source at all
        boolean asked = run.service.seams.current(token);
        if (asked) {
            oracle.subscribing(key);
        }
        run.hook("subscribe sent " + key);
        Gena answer = answerFor(s, svc);
        long sentAt = loop.nanos();
        if (answer == Gena.LATE) {
            loop.advance(Duration.ofSeconds(4));
            answer = Gena.OK;
        }
        SpeakerSub granted = null;
        long lease = answer == Gena.SHORT ? 120 : 1800;
        if (answer == Gena.OK || answer == Gena.SHORT || answer == Gena.MUTE || answer == Gena.NEW_SID) {
            s.subs.removeIf(old -> old.token.equals(token));
            granted = new SpeakerSub(svc, token, "uuid:S" + (++sids));
            granted.expires = loop.nanos() + lease * SECOND;
            s.subs.add(granted);
            if (answer != Gena.MUTE) {
                notify(s, granted, true);
            }
        }
        run.hook("subscribe answered " + key);
        log("SUBSCRIBE " + key + " -> " + answer + (granted == null ? "" : " " + granted.sid));
        if (granted != null) {
            if (asked && run.service.seams.current(token)) {
                oracle.granted(key, token, granted.sid, lease, sentAt);
            }
            return new FakeHttp.Answer(200, Map.of("SID", granted.sid, "TIMEOUT", "Second-" + lease), "");
        }
        if (asked && run.service.seams.current(token)) {
            oracle.refusedSubscribe.add(key);
        }
        return refusal(s, answer);
    }

    private FakeHttp.Answer refusal(Speaker s, Gena answer) {
        switch (answer) {
            case TIMEOUT, TIMEOUT_TWICE -> throw fail(new HttpTimeoutException("silent"));
            case UNREACHABLE -> {
                throw fail(new ConnectException("refused"));
            }
            case DISABLED -> {
                return new FakeHttp.Answer(403, Map.of(), "");
            }
            case PRECONDITION -> {
                return new FakeHttp.Answer(412, Map.of(), "");
            }
            default -> {
                return new FakeHttp.Answer(500, Map.of(), "");
            }
        }
    }

    private FakeHttp.Answer renew(Speaker s, HttpRequest request) {
        Oracle.Svc svc = service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String sid = request.headers().firstValue("SID").orElseThrow();
        long sentAt = loop.nanos();
        run.hook("renewal sent " + key);
        Gena answer = answerFor(s, svc);
        if (answer == Gena.LATE) {
            loop.advance(Duration.ofSeconds(400));
            answer = Gena.OK;
        }
        if (answer == Gena.TIMEOUT_TWICE) {
            s.answers.computeIfAbsent(svc, x -> new ArrayDeque<>()).addFirst(Gena.TIMEOUT);
            answer = Gena.TIMEOUT;
        }
        SpeakerSub sub = s.subs.stream().filter(held -> held.sid.equals(sid)).findFirst().orElse(null);
        if (sub == null && answer != Gena.TIMEOUT && answer != Gena.UNREACHABLE) {
            answer = Gena.PRECONDITION;
        }
        long lease = answer == Gena.SHORT ? 120 : 1800;
        boolean granted = answer == Gena.OK || answer == Gena.SHORT || answer == Gena.MUTE
            || answer == Gena.NEW_SID;
        String next = sid;
        if (granted) {
            sub.expires = loop.nanos() + lease * SECOND;
            if (answer == Gena.NEW_SID) {
                next = "uuid:S" + (++sids);
                sub.sid = next;
                sub.seq = 0;
                notify(s, sub, true);
            }
        } else if (sub != null && answer != Gena.TIMEOUT) {
            s.subs.remove(sub);
        }
        run.hook("renewal answered " + key);
        log("RENEW " + key + " " + sid + " -> " + answer + (granted ? " " + next : ""));
        if (granted) {
            renewTimeouts.remove(key);
            oracle.renewed(key, sid, next, lease, sentAt);
            return new FakeHttp.Answer(200, Map.of("SID", next, "TIMEOUT", "Second-" + lease), "");
        }
        Oracle.Sub held = oracle.subs.get(key);
        boolean ours = held != null && held.sid.equals(sid);
        if (answer == Gena.TIMEOUT) {
            // ruling 1: the first one ends nothing
            if (renewTimeouts.merge(key, 1, Integer::sum) >= 2 && ours) {
                renewTimeouts.remove(key);
                oracle.ended(key, "renewal given up");
            }
        } else {
            renewTimeouts.remove(key);
            if (ours) {
                oracle.ended(key, "renewal failed " + answer);
            }
        }
        return refusal(s, answer);
    }

    private FakeHttp.Answer unsubscribe(Speaker s, HttpRequest request) {
        Oracle.Svc svc = service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String sid = request.headers().firstValue("SID").orElseThrow();
        // the service lets go of it whether or not the speaker hears of that
        oracle.unsubscribed(key, sid);
        if (!s.present || s.mode != Mode.OK) {
            throw fail(new ConnectException("refused"));
        }
        s.subs.removeIf(was -> was.sid.equals(sid));
        log("UNSUBSCRIBE " + key + " " + sid);
        return ok("");
    }

    private FakeHttp.Answer soap(Speaker s, HttpRequest request, boolean main) {
        String header = request.headers().firstValue("SOAPACTION").orElse("#?");
        String action = header.substring(header.indexOf('#') + 1).replace("\"", "");
        if (action.equals("GetHouseholdID")) {
            log("GetHouseholdID " + s.number);
            if (!s.present || s.mode != Mode.OK) {
                throw fail(new ConnectException("refused"));
            }
            return ok(SoapAnswers.response(action, "DeviceProperties",
                "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
        }
        String caller = caller();
        boolean full = caller.equals("FullReads");
        Oracle.Key key = readKey(s, action, full);
        boolean starts = action.equals("GetZoneGroupState") || action.equals("Browse")
            || full && (action.equals("GetTransportInfo") || action.equals("GetVolume"));
        if (starts) {
            // a read whose first call failed may have asked no more: it ended there
            Oracle.Read left = reading.remove(key);
            if (left != null) {
                oracle.readEnds(left, false, new Event(null, null, false));
            }
            broken.remove(key);
            Oracle.Read begun = oracle.readStarts(key);
            begun.periodic = full || action.equals("Browse");
            reading.put(key, begun);
        }
        long sentNanos = loop.nanos();
        if (main) {
            run.hook("sent " + action + " " + s.number);
        }
        Mode mode = s.present ? s.mode : Mode.REFUSED;
        called(s.number, mode);
        boolean failed = mode != Mode.OK || injected(s, action, full);
        Map<Integer, Integer> boots = new HashMap<>();
        Map<Integer, Integer> leaders = new HashMap<>();
        regroup();
        speakers.stream().filter(x -> x.present && x.listed).forEach(x -> {
            boots.put(x.number, x.boot);
            leaders.put(x.number, x.leader);
        });
        String body = failed ? "" : answer(s, action);
        Event said = action.equals("GetMediaInfo") && !failed ? new Event(uri(s), null, false) : null;
        long asked = oracle.stamp();
        if (main) {
            run.hook("answered " + action + " " + s.number);
        }
        log(action + " " + s.number + " " + (caller.isEmpty() ? "-" : caller) + (failed ? " FAILED " + mode : ""));
        if (said != null && full) {
            lastMedia.put(s.number, said);
        }
        if (action.equals("GetZoneGroupState") && !failed && (served == null || asked > served.stamp())) {
            serve(new Served(asked, boots, leaders));
        }
        readProgress(key, action, full, failed);
        // the whole list was asked and answered inside the call's time, by the latest answer the household has given
        if (full && action.equals("GetZoneGroupState") && !failed && served != null && asked == served.stamp()
            && loop.nanos() - sentNanos < LinkTimings.production().callTimeout().toNanos()) {
            listRead = asked;
            listReadSent = sentNanos;
        }
        if (mode == Mode.SILENT) {
            throw fail(new HttpTimeoutException("silent"));
        }
        if (mode == Mode.REFUSED) {
            throw fail(new ConnectException("refused"));
        }
        if (mode == Mode.DISABLED) {
            return new FakeHttp.Answer(403, Map.of(), "");
        }
        if (failed) {
            return new FakeHttp.Answer(500, Map.of(), "");
        }
        return ok(body);
    }

    /** How a call of a player ended, as far as its health goes. */
    enum Calls { ANSWERED, DISABLED, FAILED }

    /** The calls of each player since the last one that ended otherwise: how, and from the first to the latest. */
    record Streak(Calls how, long from, long until) {
    }

    private final Map<Integer, Streak> streaks = new HashMap<>();

    private void called(int player, Mode mode) {
        Calls how = mode == Mode.SILENT || mode == Mode.REFUSED ? Calls.FAILED
            : mode == Mode.DISABLED ? Calls.DISABLED : Calls.ANSWERED;
        Streak streak = streaks.get(player);
        streaks.put(player, new Streak(how, streak != null && streak.how() == how ? streak.from() : loop.nanos(),
            loop.nanos()));
    }

    Streak streak(int player) {
        return streaks.get(player);
    }

    /** The stamp of the latest answer a full read of the grouping took in time. */
    long listRead = -1;
    /** When the request of the last read the service took in was sent. */
    long listReadSent = -1;

    private final Map<Integer, Event> lastMedia = new HashMap<>();
    private final Map<Oracle.Key, Boolean> broken = new HashMap<>();

    private static Oracle.Key readKey(Speaker s, String action, boolean full) {
        return switch (action) {
            case "GetZoneGroupState" -> new Oracle.Key(s.number, Oracle.Svc.ZGT);
            case "Browse" -> new Oracle.Key(s.number, Oracle.Svc.CD);
            case "GetTransportInfo", "GetMediaInfo", "GetPositionInfo" -> new Oracle.Key(s.number, Oracle.Svc.AV);
            default -> new Oracle.Key(s.number, Oracle.Svc.RC);
        };
    }

    /** A failure asked for by the script: a read that answers 500. */
    private boolean injected(Speaker s, String action, boolean full) {
        if (action.equals("GetZoneGroupState") && s.failTopology > 0) {
            s.failTopology--;
            return true;
        }
        if (action.equals("Browse") && s.failBrowse > 0) {
            s.failBrowse--;
            return true;
        }
        if (full && s.failReads > 0 && (action.equals("GetPositionInfo") || action.equals("GetMute"))) {
            s.failReads--;
            return true;
        }
        return false;
    }

    private void serve(Served next) {
        Served before = served;
        served = next;
        for (Speaker x : speakers) {
            boolean here = next.boots().containsKey(x.number);
            if (!here && (before == null || before.boots().containsKey(x.number))) {
                oracle.gone(x.number);
            } else if (here && before != null && before.boots().containsKey(x.number)
                    && !before.boots().get(x.number).equals(next.boots().get(x.number))) {
                for (Oracle.Svc svc : Oracle.Svc.values()) {
                    oracle.ended(new Oracle.Key(x.number, svc), "rebooted");
                }
            }
        }
    }

    private void readProgress(Oracle.Key key, String action, boolean full, boolean failed) {
        boolean single = action.equals("GetZoneGroupState") || action.equals("Browse");
        if (!single && !full) {
            return;
        }
        if (failed) {
            broken.put(key, true);
        }
        if (single || action.equals("GetPositionInfo") || action.equals("GetOutputFixed")) {
            Oracle.Read read = reading.remove(key);
            boolean ok = !broken.containsKey(key);
            broken.remove(key);
            if (read != null) {
                oracle.readEnds(read, ok, lastMedia.getOrDefault(key.player(), new Event(null, null, false)));
            }
        }
    }

    private String answer(Speaker s, String action) {
        String av = "AVTransport";
        String rc = "RenderingControl";
        return switch (action) {
            case "GetTransportInfo" -> SoapAnswers.response(action, av, "<CurrentTransportState>"
                + (s.playing ? "PLAYING" : "PAUSED_PLAYBACK") + "</CurrentTransportState><CurrentTransportStatus>OK"
                + "</CurrentTransportStatus><CurrentSpeed>1</CurrentSpeed>");
            case "GetMediaInfo" -> SoapAnswers.response(action, av, "<NrTracks>1</NrTracks><CurrentURI>"
                + SoapAnswers.escape(uri(s)) + "</CurrentURI><CurrentURIMetaData>" + SoapAnswers.escape(didl("Station"))
                + "</CurrentURIMetaData>");
            case "GetPositionInfo" -> SoapAnswers.response(action, av, "<Track>1</Track><TrackURI>" + HTTP
                + "</TrackURI><TrackMetaData>" + SoapAnswers.escape(didl("Track")) + "</TrackMetaData>");
            case "GetVolume" -> SoapAnswers.response(action, rc, "<CurrentVolume>" + s.volume + "</CurrentVolume>");
            case "GetMute" -> SoapAnswers.response(action, rc, "<CurrentMute>" + (s.muted ? 1 : 0) + "</CurrentMute>");
            case "GetOutputFixed" -> SoapAnswers.response(action, rc, "<CurrentFixed>0</CurrentFixed>");
            case "GetZoneGroupState" -> SoapAnswers.zoneGroupState(topology());
            case "Browse" -> favourites();
            default -> throw new IllegalStateException(action);
        };
    }

    private String favourites() {
        StringBuilder didl = new StringBuilder("<DIDL-Lite xmlns:dc=\"http://purl.org/dc/elements/1.1/\" "
            + "xmlns:upnp=\"urn:schemas-upnp-org:metadata-1-0/upnp/\" "
            + "xmlns:r=\"urn:schemas-rinconnetworks-com:metadata-1-0/\" "
            + "xmlns=\"urn:schemas-upnp-org:metadata-1-0/DIDL-Lite/\">");
        didl.append(favourite(1, "Radio One", RADIO));
        if (secondFavourite) {
            didl.append(favourite(2, "Playlist Two", CONTAINER));
        }
        int count = secondFavourite ? 2 : 1;
        return SoapAnswers.browseOf(didl.append("</DIDL-Lite>").toString(), count, count);
    }

    private static String favourite(int number, String title, String uri) {
        return "<item id=\"FV:2/" + number + "\" parentID=\"FV:2\" restricted=\"false\"><dc:title>" + title
            + "</dc:title><upnp:class>object.itemobject.item.sonos-favorite</upnp:class><res>"
            + SoapAnswers.escape(uri) + "</res><r:type>instantPlay</r:type></item>";
    }

    private static final String[] ROOMS = {"Lounge", "Kitchen", "Office"};

    static String roomKey(int number) {
        return ROOMS[number - 1].toLowerCase(java.util.Locale.ROOT);
    }

    /** As a household does: a group whose coordinator has gone takes the first member left as the new one. */
    private void regroup() {
        Map<Integer, Integer> elected = new HashMap<>();
        for (Speaker member : speakers) {
            Speaker head = speaker(member.leader);
            if (member.present && member.listed && !(head.present && head.listed)) {
                member.leader = elected.computeIfAbsent(head.number, gone -> member.number);
            }
        }
    }

    private String topology() {
        StringBuilder xml = new StringBuilder("<ZoneGroupState><ZoneGroups>");
        for (Speaker head : speakers) {
            if (!head.present || !head.listed || head.leader != head.number) {
                continue;
            }
            String uuid = FakeIds.PLAYERS.get(head.number - 1);
            xml.append("<ZoneGroup Coordinator=\"").append(uuid).append("\" ID=\"").append(uuid).append(":1\">");
            for (Speaker member : speakers) {
                if (member.present && member.listed && member.leader == head.number) {
                    xml.append("<ZoneGroupMember UUID=\"").append(FakeIds.PLAYERS.get(member.number - 1))
                        .append("\" Location=\"http://").append(InetAddress.getLoopbackAddress().getHostAddress())
                        .append(':').append(PORT + member.number).append("/xml/device_description.xml\" ZoneName=\"")
                        .append(ROOMS[member.number - 1]).append("\" Icon=\"\" Configuration=\"1\" "
                            + "SoftwareVersion=\"0.0.0-0\" SWGen=\"2\" BootSeq=\"").append(member.boot).append("\"/>");
                }
            }
            xml.append("</ZoneGroup>");
        }
        return xml.append("</ZoneGroups><VanishedDevices></VanishedDevices></ZoneGroupState>").toString();
    }
}
