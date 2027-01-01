package org.gregochr.home.hue.state.model;

import static org.gregochr.home.hue.state.model.Records.component;
import static org.gregochr.home.hue.state.model.Records.members;
import static org.gregochr.home.hue.state.model.Records.unknownOf;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

/** The Hue row of ADR-0045's table, against what has been published. */
final class HueOracle {

    /** The longest the service may take to be good again on a healthy bridge: backoff 60 s, request 5 s, slack. */
    static final long BOUND = 140 * HueRun.SECOND;

    private final HueRun run;
    HueRun.Fault fault;
    long judged;
    final Map<String, Long> ambiguous = new TreeMap<>();
    final List<String> values = new ArrayList<>();
    private long healthySince;
    private long lastGood;
    private boolean toldSinceRead;

    HueOracle(HueRun run) {
        this.run = run;
    }

    void healthyFrom(long now) {
        healthySince = now;
    }

    boolean healthyFor(long nanos) {
        return run.now() - healthySince > nanos;
    }

    void toldOnStream() {
        toldSinceRead = true;
    }

    void fullyRead() {
        toldSinceRead = false;
    }

    void failNow(String kind, String detail) {
        if (fault == null) {
            fault = new HueRun.Fault(kind, detail, run.step());
            run.log("FAULT " + kind + ": " + detail);
        }
    }

    /**
     * A topology read's correction is never told as known: the loss is said before it is merged. While one is under
     * way, on a stream that has told nothing since its full read, a known value has nothing else to change it. This is
     * judged as each state is published, since the service comes to rest only once it has said the loss.
     */
    void published(String resource, Record before, Record now) {
        offlineStandsByNothing(resource, now);
        lossStandsByNothing(resource, now);
        if (before == null || toldSinceRead || !run.life.correcting()) {
            return;
        }
        for (String member : List.of("on", "brightness")) {
            Object was = component(before, member);
            Object is = component(now, member);
            if (was != null && is != null && !was.equals(is) && !unknownOf(before).contains(member)
                    && !unknownOf(now).contains(member)) {
                failNow("CORRECTION-TOLD-AS-KNOWN " + member, resource + "." + member + " " + was + " -> " + is);
            }
        }
    }

    /** No report stands by what the stream feeds while a loss of it is counted and not yet taken in (ADR-0045). */
    private void lossStandsByNothing(String resource, Record state) {
        if (Boolean.TRUE.equals(component(state, "gone")) || run.life.seams == null
                || run.life.seams.losses() == run.life.takenIn) {
            return;
        }
        for (String member : members(state).contains("tlsFailed") ? List.of("on", "unresolved")
                : List.of("on", "brightness", "mirek", "activeScene")) {
            if (!unknownOf(state).contains(member)) {
                failNow("STOOD-BY-LOST " + member, resource + "." + member + " is stood by, a loss not yet taken in");
            }
        }
    }

    /** A report that says offline names its lights: a room's and a zone's, and the home's {@code on}. */
    private void offlineStandsByNothing(String resource, Record state) {
        if (Boolean.TRUE.equals(component(state, "gone")) || !saysOffline(state)) {
            return;
        }
        for (String member : members(state).contains("tlsFailed") ? List.of("on")
                : List.of("on", "brightness", "mirek", "activeScene")) {
            if (!unknownOf(state).contains(member)) {
                failNow("OFFLINE-STOOD-BY " + member, resource + "." + member + " is stood by beside online: false");
            }
        }
    }

    private static boolean saysOffline(Record state) {
        return Boolean.FALSE.equals(component(state, "online")) && !unknownOf(state).contains("online");
    }

    /**
     * Row "Hue bridge": going offline says the stream is lost ahead of saying offline, so when offline is published
     * no member the bridge feeds is still told as known. Judged once the listener has been told offline: a refused
     * key or a failed handshake shows the bridge as offline too, and neither is a loss.
     */
    void offlineTold() {
        run.life.reported.forEach((resource, state) -> {
            Record record = (Record) state;
            if (Boolean.TRUE.equals(component(record, "gone"))) {
                return;
            }
            for (String member : List.of("on", "brightness", "mirek", "activeScene")) {
                if (component(record, member) != null && !unknownOf(record).contains(member)) {
                    failNow("OFFLINE-BEFORE-LOSS " + member, resource + "." + member + " known when offline was told");
                }
            }
        });
    }

    private void expect(Record state, String resource, String member, boolean known) {
        boolean named = unknownOf(state).contains(member);
        judged++;
        if (known && named) {
            failNow("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown "
                + unknownOf(state));
        } else if (!known && !named) {
            failNow("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by " + unknownOf(state));
        }
    }

    /** What is published, as values only: for the run that is compared with another head's. */
    void snapshot() {
        StringBuilder snapshot = new StringBuilder().append(run.step()).append(' ');
        run.life.reported.forEach((resource, state) -> {
            snapshot.append(resource).append('{');
            for (String member : members((Record) state)) {
                if (!member.equals("unknown")) {
                    snapshot.append(component((Record) state, member)).append(';');
                }
            }
            snapshot.append('}');
        });
        values.add(snapshot.toString());
    }

    void judge() {
        Life life = run.life;
        boolean heard = life.stream != null && life.stream.open() && life.readOn == life.stream.number;
        boolean online = false;
        for (Map.Entry<String, Object> entry : life.reported.entrySet()) {
            Record state = (Record) entry.getValue();
            envelope(entry.getKey(), state);
            if (Boolean.TRUE.equals(component(state, "gone"))) {
                continue;
            }
            if (members(state).contains("tlsFailed")) {
                online = Boolean.TRUE.equals(component(state, "online"));
                bridge(entry.getKey(), state, heard);
            } else {
                expect(state, entry.getKey(), "online", onlineKnown());
                if (heard && saysOffline(state)) {
                    ambiguous.merge("counted, not either: offline said while the caught-up stream is held", 1L,
                        Long::sum);
                }
                for (String member : List.of("on", "brightness", "mirek", "activeScene")) {
                    expect(state, entry.getKey(), member, heard && !saysOffline(state));
                }
            }
        }
        overdue(heard, online);
    }

    /** At the settled end every member a state stands by is what the bridge really has. */
    void agrees(Map<String, Object> said, Map<String, Object> truth) {
        // the bridge is healthy by now: what it has is published, and as there
        truth.keySet().forEach(resource -> {
            Record state = (Record) said.get(resource);
            if (state == null || Boolean.TRUE.equals(component(state, "gone"))) {
                failNow("LEFT-GONE", resource + " is on the bridge, and is left " + state);
            }
        });
        int compared = 0;
        for (Map.Entry<String, Object> entry : said.entrySet()) {
            Record state = (Record) entry.getValue();
            Record real = (Record) truth.get(entry.getKey());
            if (real == null || Boolean.TRUE.equals(component(state, "gone"))) {
                continue;
            }
            for (String member : members(state)) {
                if (!List.of("id", "unknown", "snapshotAt", "gone").contains(member)
                        && !unknownOf(state).contains(member)
                        && compared++ >= 0
                        && !java.util.Objects.equals(component(state, member), component(real, member))) {
                    failNow("WRONG-AS-KNOWN " + member, entry.getKey() + "." + member + " is "
                        + component(state, member) + " and the bridge has " + component(real, member));
                }
            }
        }
        if (compared == 0) {
            failNow("NEVER-QUIET", "nothing known was left to compare with the bridge at the settled end");
        }
    }

    private void envelope(String resource, Record state) {
        List<String> unknown = unknownOf(state);
        if (!members(state).containsAll(unknown) || unknown.stream().distinct().count() != unknown.size()) {
            failNow("ENVELOPE", resource + " " + unknown);
        }
    }

    /** "A first attempt to connect has ended, or a change of the connection has been told." */
    private boolean onlineKnown() {
        return run.life.attemptEnded || run.life.connectionTold;
    }

    private void bridge(String resource, Record state, boolean heard) {
        Life life = run.life;
        // "the home's also not while the bridge is usable and not yet read": a stream held and nothing refused
        boolean unread = !life.everRead && life.stream != null && life.stream.open();
        expect(state, resource, "online", onlineKnown() && !unread);
        expect(state, resource, "tlsFailed", life.tlsAnswered);
        expect(state, resource, "keyRejected", life.keyAnswered);
        expect(state, resource, "id", life.everRead);
        expect(state, resource, "on", heard && !saysOffline(state));
        expect(state, resource, "unresolved", heard);
    }

    private void overdue(boolean heard, boolean online) {
        if (heard && online) {
            lastGood = run.now();
        }
        // the service may itself end a good stream, as a reconciliation does: the bound runs from when it was good
        long since = Math.max(healthySince, lastGood);
        if (run.bridge.healthy() && run.now() - since > BOUND && !(heard && online)) {
            HueNet.Stream stream = run.life.stream;
            failNow("OVERDUE", "healthy for " + (run.now() - since) / HueRun.SECOND + " s, heard=" + heard
                + " online=" + online + " stream=" + (stream == null ? "none" : stream.number + " open="
                + stream.open()) + " readOn=" + run.life.readOn);
        }
    }
}
