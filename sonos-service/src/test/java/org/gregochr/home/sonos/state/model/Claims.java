package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** One state's names against their verdicts, and how long anything may stay lost. */
final class Claims {

    private final Run run;
    private static final String STOOD_BY_BEFORE_THE_JUMP =
        "stood by before the clocks jumped, unchanged, and no probe since";

    private final Map<String, Record> last = new java.util.HashMap<>();

    Claims(Run run) {
        this.run = run;
    }

    String lastSaid(String resource) {
        return String.valueOf(last.get(resource));
    }

    void expect(Record state, String resource, Map<String, Oracle.Verdict> expected) {
        last.put(resource, state);
        List<String> unknown = unknownOf(state);
        List<String> members = java.util.Arrays.stream(state.getClass().getRecordComponents())
            .map(java.lang.reflect.RecordComponent::getName).toList();
        if (!members.containsAll(unknown) || unknown.stream().distinct().count() != unknown.size()) {
            run.fail("ENVELOPE " + resource, "unknown names " + unknown);
        }
        run.service.seams.retryTooLong().ifPresent(reason -> run.fail("RETRY-TOO-LONG", reason));
        expected.forEach((member, verdict) -> claim(resource, unknown, member, verdict));
    }

    private void claim(String resource, List<String> unknown, String member, Oracle.Verdict verdict) {
        boolean named = unknown.contains(member);
        run.judged++;
        if (verdict.label() == Oracle.Label.EITHER) {
            run.ambiguous.merge(verdict.why(), 1L, Long::sum);
        } else if (verdict.label() == Oracle.Label.KNOWN && named) {
            named(resource, unknown, member);
        } else if (verdict.label() == Oracle.Label.UNKNOWN && !named) {
            stoodBy(resource, unknown, member);
        }
    }

    /** A member named unknown that the table has as known. */
    private void named(String resource, List<String> unknown, String member) {
        if (dueAnswer(member)) {
            run.ambiguous.merge("eventing off: a failed read's retry is still to come, or nobody has answered", 1L,
                Long::sum);
        } else if (notYetPublishedAgain(resource)) {
            run.ambiguous.merge("not yet published since the clock went back", 1L, Long::sum);
        } else {
            run.fail("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown; " + unknown
                + why(resource));
        }
    }

    /** A member stood by that the table has as unknown. */
    private void stoodBy(String resource, List<String> unknown, String member) {
        if (notYetNoticed(resource, member)) {
            run.ambiguous.merge(STOOD_BY_BEFORE_THE_JUMP, 1L, Long::sum);
        } else {
            run.fail("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by; " + unknown + why(resource));
        }
    }

    /**
     * The streams a room, leading itself, was reported with and no title though its own source was vouched for: the
     * service's word that it found the stream already loaded. Each is over once no room is reported with it, as the
     * stream then starts anew (API.md).
     */
    private final Map<String, Object> foundUntitled = new java.util.HashMap<>();
    private final Map<String, Object> roomMedia = new java.util.HashMap<>();
    private final java.util.Set<String> undecided = new java.util.HashSet<>();

    /** Told of every report as it is made, not only of those judged after a step. */
    void noteFirst(String resource, Record state) {
        reportedSinceJump.add(resource);
        reportedAfterPutBack.put(resource, run.oracle.putBacks);
        if (!(state instanceof org.gregochr.home.sonos.room.RoomState)) {
            return;
        }
        Object media = Judge.component(state, component(state, "mediaKey"));
        Object leader = Judge.component(state, component(state, "coordinator"));
        Object before = roomMedia.put(resource, media);
        List<String> unknown = unknownOf(state);
        if (!java.util.Objects.equals(media, before)) {
            undecided.add(resource);
        }
        // only the first report of a room with this media that vouches for its source says how it was found
        if (media != null && resource.equals("rooms/" + leader) && !unknown.contains("source")
                && undecided.remove(resource) && unknown.contains("streamTitle")) {
            foundUntitled.put(resource, media);
        }
        foundUntitled.values().removeIf(found -> !roomMedia.containsValue(found));
    }

    boolean reportedFound(String resource, String mediaKey) {
        return mediaKey.equals(String.valueOf(foundUntitled.get(resource)));
    }

    /** A restarted service has found nothing yet. */
    void restarted() {
        foundUntitled.clear();
        roomMedia.clear();
        undecided.clear();
        // what the old service said is not the new one's word, and its art ids were its own
        last.clear();
        beforeTheJump.clear();
    }

    private final java.util.Set<String> reportedSinceJump = new java.util.HashSet<>();
    private final Map<String, Integer> reportedAfterPutBack = new java.util.HashMap<>();

    /**
     * ADR-0045: "With the clock put back the next report says the value known again", and the tick publishes: what was
     * said unknown may stand until the next report of the resource or the next tick, whichever comes first.
     */
    private boolean notYetPublishedAgain(String resource) {
        return run.oracle.putBacks > 0 && reportedAfterPutBack.getOrDefault(resource, 0) < run.oracle.putBacks
            && run.loop.nanos() - run.oracle.putBackNanos <= Oracle.EXPIRY_NOTICED;
    }

    /** What each resource said as the clocks jumped. */
    private final Map<String, Record> beforeTheJump = new java.util.HashMap<>();

    void clocksJumped() {
        beforeTheJump.clear();
        beforeTheJump.putAll(last);
        reportedSinceJump.clear();
    }

    /**
     * A source can be doubted only once something notices: until the next probe (ADR-0045, "noticed by the next probe
     * (60 s) at the latest") what was stood by before the clocks jumped, and has not changed since, may stay so.
     */
    private boolean notYetNoticed(String resource, String member) {
        Record before = beforeTheJump.get(resource);
        Record now = last.get(resource);
        // ADR-0045: "a value rightly known before it ended, and unchanged, stays as it was last reported"
        return before != null && now != null && !reportedSinceJump.contains(resource)
            && run.loop.nanos() - run.oracle.jumpedNanos <= Oracle.EXPIRY_NOTICED
            && !unknownOf(before).contains(member)
            && java.util.Objects.equals(Judge.component(before, component(before, member)),
                Judge.component(now, component(now, member)));
    }

    private static java.lang.reflect.RecordComponent component(Record record, String name) {
        for (java.lang.reflect.RecordComponent component : record.getClass().getRecordComponents()) {
            if (component.getName().equals(name)) {
                return component;
            }
        }
        throw new IllegalStateException("no member " + name + " in " + record.getClass().getSimpleName());
    }

    private static List<String> unknownOf(Record record) {
        for (java.lang.reflect.RecordComponent component : record.getClass().getRecordComponents()) {
            if (component.getName().equals("unknown")) {
                Record unknown = (Record) Judge.component(record, component);
                @SuppressWarnings("unchecked")
                List<String> names = (List<String>) Judge.component(unknown,
                    unknown.getClass().getRecordComponents()[0]);
                return names;
            }
        }
        return List.of();
    }

    /**
     * With eventing off a failed read of the grouping or the list is a loss, made up by "the anchor of the time,
     * asked after the usual wait"; with no anchor, by "a read begun afterwards, from whichever player answers first".
     */
    private boolean dueAnswer(String member) {
        boolean household = java.util.Set.of("coordinator", "members", "playersFound", "unresolved", "favourite")
            .contains(member);
        if (run.oracle.eventing || !household) {
            return false;
        }
        if (run.service.seams.anchor().isEmpty()) {
            return run.oracle.nobodyUsable();
        }
        long timeout = LinkTimings.production().callTimeout().toNanos();
        return run.service.seams.retryPending(EventService.ZONE_GROUP_TOPOLOGY, run.loop.nanos(), timeout)
            || (member.equals("favourite") || member.equals("unresolved"))
                && run.service.seams.retryPending(EventService.CONTENT_DIRECTORY, run.loop.nanos(), timeout);
    }

    private String why(String resource) {
        StringBuilder text = new StringBuilder(" |");
        for (int p = 1; p <= World.PLAYERS; p++) {
            for (Oracle.Svc svc : new Oracle.Svc[] {Oracle.Svc.AV, Oracle.Svc.RC}) {
                text.append(' ').append(describe(svc, p));
            }
        }
        text.append(" contacted=").append(run.oracle.contacted).append(" offline=").append(run.oracle.offline)
            .append(" refusing=").append(run.oracle.refusing).append(" answered=").append(run.oracle.apiAnswered)
            .append(" served=").append(run.world.served.boots().keySet()).append(" status=")
            .append(java.util.stream.IntStream.rangeClosed(1, World.PLAYERS).mapToObj(p -> {
                PlayerStatus st = run.service.link.transport().status(Wiring.id(p));
                return p + ":" + st.reachable().value() + "/" + st.refuses().value();
            }).toList()).append(" heard=").append(run.oracle.heardUri).append(" subs=")
            .append(run.oracle.subs.keySet().stream().map(k -> k.svc() + "" + k.player()).sorted().toList());
        return text.append(' ').append(describe(Oracle.Svc.ZGT, 1)).append(' ').append(describe(Oracle.Svc.CD, 1))
            .append(" now=").append(last.get(resource)).append(" link=").append(linkSources())
            .append(" resource=").append(resource).toString();
    }

    private String describe(Oracle.Svc svc, int player) {
        Oracle.Source source = run.oracle.source(svc, player);
        return source.name + "=" + run.oracle.of(svc, player).label()
            + (source.heard() ? "" : "(" + source.lossWhy + ")");
    }

    private String linkSources() {
        StringBuilder text = new StringBuilder();
        for (int p = 1; p <= World.PLAYERS; p++) {
            text.append(" p").append(p).append(':').append(run.service.seams.sources(Wiring.id(p)));
        }
        return text.toString();
    }

    /** Unknown for good on a healthy source is the worst kind: nothing may stay lost past its retry waits. */
    void judgeBound(boolean settled) {
        if (run.world.served == null) {
            if (settled) {
                run.fail("NO-HOUSEHOLD", "no topology after a long healthy spell");
            }
            return;
        }
        overdue();
        if (settled) {
            // a story may leave a speaker broken, or out of the grouping, on purpose: nothing of it can be heard
            run.world.speakers.stream()
                .filter(speaker -> speaker.mode == World.Mode.OK && speaker.listed && speaker.present)
                .forEach(this::unknownAfterSettle);
        }
    }

    private void overdue() {
        List<String> late = new ArrayList<>();
        for (World.Speaker speaker : run.world.speakers) {
            if (run.world.served.boots().containsKey(speaker.number)) {
                late.add(overdue(Oracle.Svc.AV, speaker.number, "rooms/" + World.roomKey(speaker.number), "source"));
                late.add(overdue(Oracle.Svc.RC, speaker.number, "rooms/" + World.roomKey(speaker.number), "volume"));
            }
        }
        late.add(overdue(Oracle.Svc.ZGT, 1, "rooms/" + World.roomKey(1), "coordinator"));
        late.add(overdue(Oracle.Svc.CD, 1, "household/home", "unresolved"));
        late.stream().filter(java.util.Objects::nonNull).findFirst().ifPresent(
            what -> run.fail("OVERDUE " + what.substring(0, what.indexOf(' ')).replaceAll("\\d", ""), what));
    }

    /**
     * The bound is on what the service says: a source it restored by a word the model did not count is not one it
     * names unknown for good. A room that follows another says nothing of its own transport.
     */
    private String overdue(Oracle.Svc svc, int player, String resource, String member) {
        Record said = run.published(resource);
        boolean named = said == null || unknownOf(said).contains(member);
        return named ? run.oracle.overdue(svc, player) : null;
    }

    private void unknownAfterSettle(World.Speaker speaker) {
        for (Oracle.Svc svc : Oracle.Svc.values()) {
            Oracle.Verdict verdict = run.oracle.of(svc, speaker.number);
            // a subscription granted and then silent is unknown steadily, however healthy the speaker is
            if (verdict.label() == Oracle.Label.UNKNOWN && !run.oracle.silent(svc, speaker.number)) {
                run.fail("UNKNOWN-AFTER-SETTLE " + svc, describe(svc, speaker.number) + " subs="
                    + run.oracle.subs.keySet().stream().map(k -> k.svc() + "" + k.player()).sorted().toList()
                    + " anchor=" + run.oracle.anchor(svc) + " home=" + last.get("household/home")
                    + " link=" + linkSources());
            }
        }
    }
}
