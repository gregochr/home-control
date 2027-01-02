package org.gregochr.home.sonos.state.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.gregochr.home.sonos.room.HomeState;

import org.gregochr.home.sonos.upnp.link.LinkTimings;

/** The table's rows for the household. */
final class HomeClaims {

    private final Run run;
    private final Claims claims;

    HomeClaims(Run run, Claims claims) {
        this.run = run;
        this.claims = claims;
    }

    void judge(HomeState state) {
        Oracle oracle = run.oracle;
        Verdict topology = oracle.of(Oracle.Svc.ZGT, 1);
        List<Integer> served = List.copyOf(run.world.served.boots().keySet());
        // the household's flags are said of the players the service has read of; a served one it has not is no
        // player of its yet. That the list it holds catches up with the served one is checked on its own.
        List<Integer> players = oracle.named.get().isEmpty() ? served : List.copyOf(oracle.named.get());
        boolean usable = players.stream().anyMatch(p -> oracle.contacted.contains(p) && !oracle.offline.contains(p)
            && !oracle.refusing.contains(p));
        Map<String, Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Verdict.KNOWN);
        expected.put("discovery", Verdict.KNOWN);
        expected.put("playersFound", topology);
        expected.put("unresolved", topology.and(RoomClaims.favouritesVerdict(oracle)));
        expected.put("online", usable || players.stream().allMatch(oracle.contacted::contains) ? Verdict.KNOWN
            : Verdict.UNKNOWN);
        heldIsServed(topology);
        expected.put("apiDisabled", everyApi(players) ? Verdict.KNOWN : Verdict.UNKNOWN);
        droppedChange(state, served, expected);
        expected.put("relay", Verdict.UNKNOWN);
        claims.expect(state, "household/home", expected);
    }

    /** The household's flags and {@code eventsSilent}, which a dropped change of grouping may leave behind. */
    private void droppedChange(HomeState state, List<Integer> served, Map<String, Verdict> expected) {
        Oracle oracle = run.oracle;
        // only a queue of a few calls, this run's own, stays behind: the real one holds 1024 (ListenerHub) and the
        // full read that follows an overflow brings the grouping again (ADR-0045, "a full queue ... its own drops")
        // ADR-0045: from a dropped change until the read that recovers from it, said from players that have left, or
        // without players the dropped change had named: only while the list the states count from is not the served one
        // it ends within a minute, when the tick's net has asked; or, as docs/BACKLOG.md has it, with the next
        // grouping that is heard, where the newest one was the dropped one
        boolean justDropped = run.droppedAt >= 0 && (run.loop.nanos() - run.droppedAt <= Oracle.EXPIRY_NOTICED
            || run.service.link.transport().topology().map(t -> t.readSeq() > run.heardGrouping).orElse(false));
        if (justDropped && oracle.topologyDropped && !oracle.toldPlayers.equals(java.util.Set.copyOf(served))) {
            expected.put("online", Verdict.either("household counted from before a dropped change"));
            expected.put("apiDisabled", Verdict.either("household counted from before a dropped change"));
        }
        Verdict silent = eventsSilent(state.eventsSilent());
        // until the grouping's listeners are told who left, the link still holds their subscriptions, silent ones too
        if (justDropped && oracle.topologyDropped && !oracle.toldPlayers.equals(java.util.Set.copyOf(served))
                && silent.label() == Oracle.Label.UNKNOWN) {
            silent = Verdict.either("subscriptions of players a dropped change had left out may be held still");
        }
        expected.put("eventsSilent", silent);
    }

    /** ADR-0045: "enough players have answered a check to say it" - "none" needs one that answered. */
    private boolean everyApi(List<Integer> players) {
        Oracle oracle = run.oracle;
        return players.stream().anyMatch(oracle.refusing::contains)
            || players.stream().anyMatch(oracle.apiAnswered::contains)
            && players.stream().allMatch(p -> oracle.apiAnswered.contains(p) || oracle.offline.contains(p));
    }

    /**
     * The grouping held must be the one served: once a full read has taken the latest answer in and the grouping is
     * vouched for, its players and who leads them are that answer's.
     */
    private void heldIsServed(Verdict topology) {
        if (topology == Verdict.KNOWN && run.world.listRead == run.world.served.stamp()
                && !groupingHeld().equals(run.world.served.leaders())) {
            run.fail("STALE-GROUPING", "the grouping held is " + groupingHeld() + " though "
                + run.world.served.leaders() + " was read");
        }
    }

    /**
     * The household's report of a new subscription waits for its first event, or for the time allowed for one: until
     * then, with no other subscription heard, it may still say what it said with none.
     */
    private boolean justGranted() {
        long now = run.loop.nanos();
        long wait = LinkTimings.production().initialEventWait().toNanos();
        return run.oracle.subs.values().stream()
            .noneMatch(sub -> sub.heard || now - sub.grantedAt > wait);
    }

    /**
     * "At least one subscription is held, live or known to be silent". Held is the service's: a player's own are
     * held while their lease runs, offline and refusing or not; the household's two only by the anchor, the link
     * giving them up without a word to a player the anchor has left. With eventing off there is none to wait for.
     */
    private Verdict eventsSilent(boolean toldSilent) {
        Oracle oracle = run.oracle;
        if (!oracle.eventing) {
            return Verdict.KNOWN;
        }
        Integer anchor = oracle.anchored.get();
        long now = run.loop.nanos();
        long latest = oracle.subs.entrySet().stream()
            .filter(e -> oracle.named.get().contains(e.getKey().player()))
            // one the grouping says has started since is given up: its SID died with the restart
            .filter(e -> !givenUp(e.getKey().player(), e.getValue()))
            .filter(e -> !Oracle.household(e.getKey().svc()) || Integer.valueOf(e.getKey().player()).equals(anchor))
            .mapToLong(e -> e.getValue().leaseEnd).max().orElse(Long.MIN_VALUE);
        if (latest >= now) {
            return justGranted() ? Verdict.either("subscriptions just granted and unheard: not yet told of")
                : Verdict.KNOWN;
        }
        if (latest != Long.MIN_VALUE && now <= latest + Oracle.EXPIRY_NOTICED) {
            return Verdict.leaseJustOver(latest);
        }
        // "held, live or known to be silent": that none arrive may be known with none held. "Not silent" may not
        return toldSilent ? Verdict.either("no subscription held, and said to be silent")
            : Verdict.UNKNOWN;
    }

    /**
     * A player's subscriptions the service has let go of are held no longer, where there is a cause to let go: it is
     * offline, refuses, has left, or has restarted since they were asked for.
     */
    private boolean givenUp(int player, Oracle.Sub sub) {
        Oracle oracle = run.oracle;
        boolean cause = oracle.offline.contains(player) || oracle.refusing.contains(player)
            || oracle.players.departed(player) || sub.boot != heldBoot(player);
        return cause && !run.service.seams.current(sub.token);
    }

    private long heldBoot(int player) {
        return run.service.link.transport().topology().stream().flatMap(t -> t.players().stream())
            .filter(x -> Wiring.number(x.id()) == player).mapToLong(x -> x.bootSeq()).findFirst().orElse(-1);
    }

    /** Each player of the grouping the service holds, and who leads it. */
    private Map<Integer, Integer> groupingHeld() {
        Map<Integer, Integer> leaders = new TreeMap<>();
        run.service.link.transport().topology().ifPresent(t -> t.groups().forEach(group -> group.members().forEach(
            member -> leaders.put(Wiring.number(member),
                Wiring.number(group.coordinator())))));
        return leaders;
    }
}
