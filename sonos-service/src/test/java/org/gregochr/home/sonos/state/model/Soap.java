package org.gregochr.home.sonos.state.model;

import java.net.ConnectException;
import java.net.http.HttpConnectTimeoutException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.util.HashMap;
import java.util.Map;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SoapAnswers;
import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** SOAP: the calls of the service, the reads they make up, and what the model is told of each. */
final class Soap {

    private static final StackWalker STACK = StackWalker.getInstance();

    /** One call as the speaker takes it: what it says, and what the household was when it said it. */
    private record Taken(boolean failed, String body, World.Event said, long asked, World.Served household) {
    }

    private final World world;
    private final Loop loop;
    private final Run run;
    private final Map<Oracle.Key, Oracle.Read> reading = new HashMap<>();
    private final Map<Integer, World.Event> lastMedia = new HashMap<>();
    private final Map<Oracle.Key, Boolean> broken = new HashMap<>();

    Soap(World world, Loop loop, Run run) {
        this.world = world;
        this.loop = loop;
        this.run = run;
    }

    void forget() {
        reading.clear();
        broken.clear();
        lastMedia.clear();
    }

    /** A household's id, and the two calls of a play of this service's. */
    private static final java.util.Set<String> NOT_READS = java.util.Set.of("GetHouseholdID", "SetAVTransportURI",
        "Play");

    private static String caller() {
        return STACK.walk(frames -> frames.map(f -> f.getClassName().substring(f.getClassName().lastIndexOf('.') + 1))
            .map(n -> n.contains("$") ? n.substring(0, n.indexOf('$')) : n)
            .filter(n -> n.equals("FullReads") || n.equals("SpeakerCheck") || n.equals("FavouritesCache"))
            .findFirst().orElse(""));
    }

    FakeHttp.Answer handle(World.Speaker s, HttpRequest request, boolean main) {
        String header = request.headers().firstValue("SOAPACTION").orElse("#?");
        String action = header.substring(header.indexOf('#') + 1).replace("\"", "");
        if (NOT_READS.contains(action)) {
            return notARead(s, action);
        }
        String caller = caller();
        boolean full = caller.equals("FullReads");
        Oracle.Key key = readKey(s, action, full);
        if (starts(action, full)) {
            begin(key, full || action.equals("Browse"), caller.isEmpty() && action.equals("GetZoneGroupState"));
        }
        long sentNanos = loop.nanos();
        // the reads of the grouping count in the order they were begun: one overtaken by a later one is not served
        long asked = world.oracle.stamp();
        if (main) {
            run.hook("sent " + action + " " + s.number);
        }
        World.Mode mode = s.present ? s.mode : World.Mode.REFUSED;
        world.called(s.number, mode);
        Taken taken = take(s, action, asked, mode != World.Mode.OK || searchFails(caller, action)
            || injected(s, action, full));
        if (main) {
            run.hook("answered " + action + " " + s.number);
        }
        world.log(action + " " + s.number + " " + (caller.isEmpty() ? "-" : caller)
            + (taken.failed() ? " FAILED " + mode : ""));
        heard(s, key, action, full, taken);
        wholeList(action, full, taken, sentNanos);
        return respond(mode, taken);
    }

    /** A play of this service's: the load is taken before the call that is to time out does so. */
    private FakeHttp.Answer played(World.Speaker s, String action) {
        world.log(action + " " + s.number + " " + s.play);
        World.Mode mode = s.present ? s.mode : World.Mode.REFUSED;
        if (mode != World.Mode.OK) {
            world.called(s.number, mode);
            throw World.fail(new ConnectException("refused"));
        }
        boolean set = action.equals("SetAVTransportURI");
        // a refusal takes nothing
        if (s.play == World.Play.REFUSED) {
            world.called(s.number, mode);
            return new FakeHttp.Answer(500, Map.of(), "");
        }
        if (set) {
            s.media = World.Media.HTTP_STREAM;
            s.playedUri = s.asked;
            s.loadedTitle = s.askedTitle;
            s.loadedRun = world.serviceRun;
            world.changed(s, Oracle.Svc.AV, true);
        }
        if (set && s.play == World.Play.SET_TIMED_OUT_THOUGH_TAKEN || !set && s.play == World.Play.PLAY_TIMED_OUT) {
            world.called(s.number, World.Mode.SILENT);
            throw World.fail(new HttpTimeoutException("silent"));
        }
        world.called(s.number, mode);
        return World.ok(SoapAnswers.response(action, "AVTransport", ""));
    }

    private FakeHttp.Answer notARead(World.Speaker s, String action) {
        return action.equals("GetHouseholdID") ? householdId(s, action) : played(s, action);
    }

    private FakeHttp.Answer householdId(World.Speaker s, String action) {
        world.log("GetHouseholdID " + s.number);
        if (!s.present || s.mode != World.Mode.OK) {
            throw World.fail(new ConnectException("refused"));
        }
        return World.ok(SoapAnswers.response(action, "DeviceProperties",
            "<CurrentHouseholdID>" + FakeIds.HOUSEHOLD_1 + "</CurrentHouseholdID>"));
    }

    private static boolean starts(String action, boolean full) {
        return action.equals("GetZoneGroupState") || action.equals("Browse")
            || full && (action.equals("GetTransportInfo") || action.equals("GetVolume"));
    }

    private void begin(Oracle.Key key, boolean periodic, boolean search) {
        // a read whose first call failed may have asked no more: it ended there
        Oracle.Read left = reading.remove(key);
        if (left != null) {
            world.oracle.readEnds(left, false, new World.Event(null, null, false));
        }
        broken.remove(key);
        Oracle.Read begun = world.oracle.readStarts(key);
        begun.periodic = periodic;
        begun.search = search;
        reading.put(key, begun);
    }

    private Taken take(World.Speaker s, String action, long asked, boolean failed) {
        Map<Integer, Integer> boots = new HashMap<>();
        Map<Integer, Integer> leaders = new HashMap<>();
        world.regroup();
        world.speakers.stream().filter(x -> x.present && x.listed).forEach(x -> {
            boots.put(x.number, x.boot);
            leaders.put(x.number, x.leader);
        });
        String body = failed ? "" : Bodies.answer(world, s, action);
        World.Event said = action.equals("GetMediaInfo") && !failed
            ? new World.Event(world.uri(s), null, false) : null;
        return new Taken(failed, body, said, asked, new World.Served(asked, boots, leaders));
    }

    private void heard(World.Speaker s, Oracle.Key key, String action, boolean full, Taken taken) {
        if (taken.said() != null) {
            world.oracle.media.answered(s.number, taken.said().uri());
        }
        if (taken.said() != null && full) {
            lastMedia.put(s.number, taken.said());
        }
        if (action.equals("GetZoneGroupState") && !taken.failed()
                && (world.served == null || taken.asked() > world.served.stamp())) {
            serve(taken.household());
        }
        readProgress(key, action, full, taken.failed());
    }

    /** The whole list was asked and answered inside the call's time, by the latest answer the household has given. */
    private void wholeList(String action, boolean full, Taken taken, long sentNanos) {
        if (full && action.equals("GetZoneGroupState") && !taken.failed() && world.served != null
                && taken.asked() == world.served.stamp()
                && loop.nanos() - sentNanos < LinkTimings.production().callTimeout().toNanos()) {
            world.listRead = taken.asked();
            world.listReadSent = sentNanos;
        }
    }

    private static FakeHttp.Answer respond(World.Mode mode, Taken taken) {
        if (mode == World.Mode.SILENT) {
            throw World.fail(new HttpTimeoutException("silent"));
        }
        if (mode == World.Mode.CONNECT_TIMEOUT) {
            throw World.fail(new HttpConnectTimeoutException("no connection"));
        }
        if (mode == World.Mode.REFUSED) {
            throw World.fail(new ConnectException("refused"));
        }
        if (mode == World.Mode.DISABLED) {
            return new FakeHttp.Answer(403, Map.of(), "");
        }
        if (taken.failed()) {
            return new FakeHttp.Answer(500, Map.of(), "");
        }
        return World.ok(taken.body());
    }

    private static Oracle.Key readKey(World.Speaker s, String action, boolean full) {
        return switch (action) {
            case "GetZoneGroupState" -> new Oracle.Key(s.number, Oracle.Svc.ZGT);
            case "Browse" -> new Oracle.Key(s.number, Oracle.Svc.CD);
            case "GetTransportInfo", "GetMediaInfo", "GetPositionInfo" -> new Oracle.Key(s.number, Oracle.Svc.AV);
            default -> new Oracle.Key(s.number, Oracle.Svc.RC);
        };
    }

    private boolean searchFails(String caller, String action) {
        boolean fails = world.searchesFail && caller.isEmpty() && action.equals("GetZoneGroupState");
        if (fails) {
            world.searchesFailed++;
        }
        return fails;
    }

    /** A failure asked for by the script: a read that answers 500. */
    private boolean injected(World.Speaker s, String action, boolean full) {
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

    private void serve(World.Served next) {
        World.Served before = world.served;
        world.served = next;
        for (World.Speaker x : world.speakers) {
            boolean here = next.boots().containsKey(x.number);
            if (!here && (before == null || before.boots().containsKey(x.number))) {
                world.oracle.gone(x.number);
                run.judge.forgotten(x.number);
            } else if (here && before != null && before.boots().containsKey(x.number)
                    && !before.boots().get(x.number).equals(next.boots().get(x.number))) {
                world.oracle.media.rebootedUntold.add(x.number);
                for (Oracle.Svc svc : Oracle.Svc.values()) {
                    world.oracle.ended(new Oracle.Key(x.number, svc), "rebooted");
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
                World.Event none = new World.Event(null, null, false);
                world.oracle.readEnds(read, ok, lastMedia.getOrDefault(key.player(), none));
            }
        }
    }
}
