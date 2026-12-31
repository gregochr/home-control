package org.gregochr.home.sonos.state.model;

import java.util.HashMap;
import java.util.Map;
import java.util.Set;

/** The players' health and membership as the table has them: who is there to ask, and what going loses. */
final class Players {

    private final Oracle oracle;
    private final LongClock now;
    /** Since when each player has last been there to ask: nothing is overdue for the time it was not. */
    private final Map<Integer, Long> answeringSince = new HashMap<>();
    /** Whom the service's topology named at its last publication. */
    private Set<Integer> namedBefore = Set.of();
    /** When there was last somebody to ask again after nobody. */
    private long somebodySince;
    /** Players that have left the topology, until they answer again. */
    private final Set<Integer> departed = new java.util.HashSet<>();
    private boolean hadSomebody;

    Players(Oracle oracle, LongClock now) {
        this.oracle = oracle;
        this.now = now;
    }

    long somebodySince() {
        return somebodySince;
    }

    long answeringSince(int player) {
        return answeringSince.getOrDefault(player, 0L);
    }

    boolean departed(int player) {
        return departed.contains(player);
    }

    boolean usable(int player) {
        // one that left the grouping is "asleep or gone" until a check of it has been answered, whatever a read of it
        // answers meanwhile
        return !oracle.offline.contains(player) && !oracle.refusing.contains(player)
            && !(departed.contains(player) && !oracle.contacted.contains(player));
    }

    /**
     * What the service now holds of a player's health. Which calls count is the service's own, older rule and no part
     * of the table, so it is taken as told; the table's part is what being offline or refusing loses.
     */
    void status(int player, Boolean reachable, Boolean refuses) {
        boolean somebody = !nobodyUsable();
        lastGone();
        reaches(player, reachable);
        refuses(player, refuses);
        lastGone();
        oracle.reads.restoreWaiting(player);
        if (!somebody && !nobodyUsable()) {
            somebodySince = now.nanos();
        }
    }

    private void reaches(int player, Boolean reachable) {
        // the service forgets a speaker that drops out of a topology, and says so by saying nothing of it: what it
        // had said of it goes too, and one named again is one not yet checked
        if (reachable == null) {
            // forgotten after it was heard: it left a grouping this model was not told of, between two that named it
            if (oracle.contacted.remove(player) && !oracle.named.get().contains(player)) {
                departed.add(player);
            }
            oracle.offline.remove(player);
            return;
        }
        boolean settled = oracle.contacted.add(player);
        departed.remove(player);
        if (reachable) {
            if (settled || oracle.offline.contains(player)) {
                answeringSince.put(player, now.nanos());
            }
            oracle.offline.remove(player);
        } else if (oracle.offline.add(player)) {
            silenced(player, "offline");
        }
    }

    private void refuses(int player, Boolean refuses) {
        if (refuses == null) {
            oracle.apiAnswered.remove(player);
            oracle.refusing.remove(player);
            return;
        }
        oracle.apiAnswered.add(player);
        if (!refuses) {
            oracle.refusing.remove(player);
        } else if (oracle.refusing.add(player)) {
            silenced(player, "refusing");
        }
    }

    /** A player the topology names afresh is there to ask from now: nothing of it is overdue for the time before. */
    void namedNow() {
        Set<Integer> current = oracle.named.get();
        current.stream().filter(p -> !namedBefore.contains(p)).forEach(p -> answeringSince.put(p, now.nanos()));
        namedBefore = current;
    }

    /** "No usable player left (offline, asleep, refusing, gone)". One never tried is none of these. */
    boolean nobodyUsable() {
        for (int p = 1; p <= World.PLAYERS; p++) {
            // one never yet reached is not usable either: it is the last that was, going, that loses the household
            if (oracle.contacted.contains(p) && !oracle.offline.contains(p) && !oracle.refusing.contains(p)
                    && !departed.contains(p)) {
                return false;
            }
        }
        return true;
    }

    /**
     * "Somebody to read from: a player that is usable, or one not yet checked. When the last of them goes (offline,
     * asleep, refusing, gone, or found never to have been there) the grouping and the favourites are lost."
     */
    boolean somebodyToRead() {
        for (int p : oracle.named.get()) {
            if (!oracle.contacted.contains(p) || !oracle.offline.contains(p) && !oracle.refusing.contains(p)) {
                return true;
            }
        }
        return false;
    }

    /** Looks whether the last has gone since it last looked; said too when the grouping the service holds changes. */
    void lastGone() {
        boolean somebody = somebodyToRead();
        if (hadSomebody && !somebody && !oracle.eventing) {
            oracle.lose(oracle.source(Oracle.Svc.ZGT, 1), "no usable player left");
            oracle.lose(oracle.source(Oracle.Svc.CD, 1), "no usable player left");
        }
        hadSomebody = somebody;
    }

    private void silenced(int player, String why) {
        for (Oracle.Svc svc : Oracle.Svc.values()) {
            if (!Oracle.household(svc) || oracle.eventing && Integer.valueOf(player).equals(oracle.anchor(svc))) {
                oracle.lose(oracle.source(svc, player), why);
            }
        }
        oracle.originLost.add(player);
        oracle.originRaced.remove(player);
    }

    /** The player is no longer in the household's topology: "asleep or gone". */
    void gone(int player) {
        for (Oracle.Svc svc : Oracle.Svc.values()) {
            oracle.ended(new Oracle.Key(player, svc), "player gone");
        }
        oracle.lose(oracle.source(Oracle.Svc.AV, player), "player gone");
        oracle.lose(oracle.source(Oracle.Svc.RC, player), "player gone");
        oracle.originLost.add(player);
        oracle.originRaced.remove(player);
        oracle.contacted.remove(player);
        oracle.apiAnswered.remove(player);
        oracle.offline.remove(player);
        oracle.refusing.remove(player);
        departed.add(player);
        oracle.refusedSubscribe.removeIf(key -> key.player() == player);
        lastGone();
    }
}
