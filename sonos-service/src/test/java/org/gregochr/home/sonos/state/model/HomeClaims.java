package org.gregochr.home.sonos.state.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.TreeMap;

import org.gregochr.home.sonos.room.HomeState;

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
        Oracle.Verdict topology = oracle.of(Oracle.Svc.ZGT, 1);
        List<Integer> served = List.copyOf(run.world.served.boots().keySet());
        // the household's flags are said of the players the service has read of; a served one it has not is no
        // player of its yet. That the list it holds catches up with the served one is checked on its own.
        List<Integer> players = oracle.named.get().isEmpty() ? served : List.copyOf(oracle.named.get());
        boolean usable = players.stream().anyMatch(p -> oracle.contacted.contains(p) && !oracle.offline.contains(p)
            && !oracle.refusing.contains(p));
        Map<String, Oracle.Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Oracle.Verdict.KNOWN);
        expected.put("discovery", Oracle.Verdict.KNOWN);
        expected.put("playersFound", topology);
        expected.put("unresolved", topology.and(RoomClaims.favouritesVerdict(oracle)));
        expected.put("online", usable || players.stream().allMatch(oracle.contacted::contains) ? Oracle.Verdict.KNOWN
            : Oracle.Verdict.UNKNOWN);
        heldIsServed(topology);
        expected.put("apiDisabled", everyApi(players) ? Oracle.Verdict.KNOWN : Oracle.Verdict.UNKNOWN);
        // only a queue of a few calls, this run's own, stays behind: the real one holds 1024 (ListenerHub) and the
        // full read that follows an overflow brings the grouping again (ADR-0045, "a full queue ... its own drops")
        // "only if a player has left": the list the service counts from may still hold one the household no longer has
        if (oracle.topologyDropped && served.size() < World.PLAYERS) {
            expected.put("online", Oracle.Verdict.either("household counted from before a dropped change"));
            expected.put("apiDisabled", Oracle.Verdict.either("household counted from before a dropped change"));
        }
        expected.put("eventsSilent", eventsSilent());
        expected.put("relay", Oracle.Verdict.UNKNOWN);
        claims.expect(state, "household/home", expected);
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
    private void heldIsServed(Oracle.Verdict topology) {
        if (topology == Oracle.Verdict.KNOWN && run.world.listRead == run.world.served.stamp()
                && !groupingHeld().equals(run.world.served.leaders())) {
            run.fail("STALE-GROUPING", "the grouping held is " + groupingHeld() + " though "
                + run.world.served.leaders() + " was read");
        }
    }

    /**
     * "Unknown until a subscription exists, and again when none is left"; one refused and to be tried again may still
     * say silent. With eventing off there is none to wait for, and it is known.
     */
    private Oracle.Verdict eventsSilent() {
        Oracle oracle = run.oracle;
        List<Integer> holders = oracle.subs.keySet().stream().map(Oracle.Key::player)
            .filter(oracle.named.get()::contains).toList();
        if (!oracle.eventing || holders.stream().anyMatch(this::usable)) {
            return Oracle.Verdict.KNOWN;
        }
        // the link drops an unusable player's subscriptions without a word to it, so the speaker still holds them
        if (!holders.isEmpty()) {
            return Oracle.Verdict.either("held, as far as the speakers know, only by offline or refusing players");
        }
        boolean retrying = oracle.refusedSubscribe.stream()
            .anyMatch(key -> oracle.named.get().contains(key.player()));
        return retrying ? Oracle.Verdict.either("no subscription held, a refused one is to be tried again")
            : Oracle.Verdict.UNKNOWN;
    }

    private boolean usable(int player) {
        return !run.oracle.offline.contains(player) && !run.oracle.refusing.contains(player);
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
