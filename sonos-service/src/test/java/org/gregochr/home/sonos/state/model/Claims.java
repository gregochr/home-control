package org.gregochr.home.sonos.state.model;

import java.util.ArrayList;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.room.RoomState;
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

    void expect(Record state, String resource, Map<String, Verdict> expected) {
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

    private void claim(String resource, List<String> unknown, String member, Verdict verdict) {
        boolean named = unknown.contains(member);
        run.judged++;
        // eventsSilent stands on a subscription being held, which an ended lease leaves it until the sweep
        if (verdict.label() == Oracle.Label.EITHER && !named && !member.equals("eventsSilent")
                && reportedAt.getOrDefault(resource, 0L) > verdict.ended()) {
            // "a value rightly known before it ended ... stays as it was last reported": a new report says the loss
            run.fail("KNOWN-ON-ENDED-LEASE " + member, resource + "." + member + " is stood by in a report made after"
                + " the lease ended; " + unknown + why(resource));
        } else if (verdict.label() == Oracle.Label.EITHER) {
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
        } else if (GROUPING.contains(member) && justRestored()) {
            // ADR-0045: a source found not to be vouched for is counted lost and asked for after 1 s, "the look that
            // found it may be out of date by then"; a read already on its way does not spare that wait
            run.ambiguous.merge("grouping asked again a second after a look that was out of date", 1L, Long::sum);
        } else {
            run.fail("UNKNOWN-ON-HEALTHY " + member, resource + "." + member + " is named unknown; " + unknown
                + why(resource));
        }
    }

    private static final java.util.Set<String> GROUPING =
        java.util.Set.of("coordinator", "members", "playersFound", "unresolved");

    private boolean justRestored() {
        Oracle.Source grouping = run.oracle.source(Oracle.Svc.ZGT, 1);
        return grouping.restoredAt >= 0 && run.loop.nanos() - grouping.restoredNanos <= 2_000_000_000L;
    }

    /** A member stood by that the table has as unknown. */
    private void stoodBy(String resource, List<String> unknown, String member) {
        if (run.oracle.topologyDropped && !run.oracle.media.rebootedUntold.isEmpty()) {
            // a speaker restarted and the queue dropped the grouping that said so: the service holds its
            // subscriptions as live until it is told one. It ends with that grouping
            run.ambiguous.merge("a restart only a dropped grouping has said", 1L, Long::sum);
        } else if (notYetNoticed(resource, member)) {
            run.ambiguous.merge(STOOD_BY_BEFORE_THE_JUMP, 1L, Long::sum);
        } else if (silenceCheckStillToRun()) {
            run.ambiguous.merge("a silent subscription whose check has fallen due and not yet run", 1L, Long::sum);
        } else {
            run.fail("KNOWN-ON-DEAD " + member, resource + "." + member + " is stood by; " + unknown + why(resource));
        }
    }

    /**
     * The check of a first event has fallen due and its work still waits, with the link holding the source live yet.
     * Only while work waits: with none left, a silence nobody noticed fails as before.
     */
    private boolean silenceCheckStillToRun() {
        long wait = LinkTimings.production().initialEventWait().toNanos();
        return run.loop.workStillToRun()
            && run.oracle.subs.entrySet().stream().anyMatch(entry -> !entry.getValue().heard
            && run.loop.nanos() - entry.getValue().grantedAt > wait
            && run.service.seams.live(Wiring.id(entry.getKey().player()), service(entry.getKey().svc())));
    }

    private static EventService service(Oracle.Svc svc) {
        return switch (svc) {
            case AV -> EventService.AV_TRANSPORT;
            case RC -> EventService.RENDERING_CONTROL;
            case ZGT -> EventService.ZONE_GROUP_TOPOLOGY;
            case CD -> EventService.CONTENT_DIRECTORY;
        };
    }

    /** Told of every report as it is made, not only of those judged after a step. */
    void noteFirst(String resource) {
        reportedSinceJump.add(resource);
        reportedAt.put(resource, run.loop.nanos());
        reportedAfterPutBack.put(resource, run.oracle.putBacks);
    }

    /** A restarted service's word is its own. */
    void restarted() {
        // what the old service said is not the new one's word, and its art ids were its own
        last.clear();
        beforeTheJump.clear();
        reportedAt.clear();
    }

    private final Map<String, Long> reportedAt = new java.util.HashMap<>();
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
        long timeout = callTimeoutNanos();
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
        // BACKLOG "A speaker named back by a dropped grouping", its second order: the dropped publication swapped
        // the whole household, and nothing of the one served is ever followed. It ends with a grouping told
        if (run.oracle.topologyDropped && java.util.Collections.disjoint(run.oracle.toldPlayers,
                run.world.served.boots().keySet())) {
            run.ambiguous.merge("BACKLOG the whole household swapped in a dropped change", 1L, Long::sum);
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
        // the grouping by a member that hangs on it alone, whichever players there are
        late.add(overdue(Oracle.Svc.ZGT, 1, "household/home", "playersFound"));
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
        // a room that follows another says its coordinator's transport, and nothing of its own
        if (svc == Oracle.Svc.AV && said instanceof RoomState room
                && !room.coordinator().equals(World.roomKey(player))) {
            return null;
        }
        boolean named = said == null || unknownOf(said).contains(member);
        String late = named ? run.oracle.overdue(svc, player) : null;
        if (late != null && Oracle.household(svc) && grownWait(svc)) {
            run.ambiguous.merge("BACKLOG the wait for a failed read is not started over", 1L, Long::sum);
            return null;
        }
        return late;
    }

    /**
     * BACKLOG "The wait for a failed read is not started over": after a time with nobody to ask, the retry still to
     * come was set to wait longer than the failures counted here make it. It ends with that retry, a sweep at most.
     */
    private boolean grownWait(Oracle.Svc svc) {
        Oracle.Source source = run.oracle.source(svc, 1);
        long now = run.loop.nanos();
        long table = Math.min(Bound.SWEEP, Oracle.SECOND << Math.min(Math.max(source.failures, 1) - 1, 9));
        EventService service = svc == Oracle.Svc.ZGT
            ? EventService.ZONE_GROUP_TOPOLOGY : EventService.CONTENT_DIRECTORY;
        return run.oracle.players.somebodySince() > source.restoredNanos
            && now - Math.max(source.lostNanos, source.lastReadNanos) <= Bound.SWEEP + 6 * Oracle.SECOND
            && run.service.seams.pendingWait(service, now, callTimeoutNanos()) > table;
    }

    private void unknownAfterSettle(World.Speaker speaker) {
        for (Oracle.Svc svc : Oracle.Svc.values()) {
            Verdict verdict = run.oracle.of(svc, speaker.number);
            // a subscription granted and then silent is unknown steadily, however healthy the speaker is
            if (verdict.label() == Oracle.Label.UNKNOWN && !run.oracle.silent(svc, speaker.number)) {
                run.fail("UNKNOWN-AFTER-SETTLE " + svc, describe(svc, speaker.number) + " subs="
                    + run.oracle.subs.keySet().stream().map(k -> k.svc() + "" + k.player()).sorted().toList()
                    + " anchor=" + run.oracle.anchor(svc) + " home=" + last.get("household/home")
                    + " link=" + linkSources());
            }
        }
    }

    private static long callTimeoutNanos() {
        return LinkTimings.production().callTimeout().toNanos();
    }
}
