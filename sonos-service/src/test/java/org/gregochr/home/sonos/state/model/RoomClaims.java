package org.gregochr.home.sonos.state.model;

import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.room.RoomState;
import org.gregochr.home.sonos.testing.FakeIds;

/** The table's rows for a room. */
final class RoomClaims {

    /** What a room whose player is known not to be usable stands by none of, whoever leads its group. */
    static final List<String> STOOD_BY_BY_NOBODY = List.of("volume", "muted", "fixedVolume", "playback",
        "source", "track", "favourite", "item", "streamTitle", "art");

    /** What a member takes from its coordinator. */
    static final List<String> SHARED = List.of("playback", "source", "track", "favourite", "item", "streamTitle",
        "art");

    private final Run run;
    private final Claims claims;

    RoomClaims(Run run, Claims claims) {
        this.run = run;
        this.claims = claims;
    }

    void judge(int p, RoomState state) {
        int c = leader(p, state);
        Verdict topology = run.oracle.of(Oracle.Svc.ZGT, p);
        Verdict shared = shared(p, c, topology);
        Verdict rendering = run.oracle.of(Oracle.Svc.RC, p);
        String uri = run.oracle.heardUri.get(c);
        Verdict media = media(c, uri, shared);
        Map<String, Verdict> expected = new LinkedHashMap<>();
        expected.put("id", Verdict.KNOWN);
        expected.put("online", run.oracle.contacted.contains(p) ? Verdict.KNOWN : Verdict.UNKNOWN);
        expected.put("apiDisabled", run.oracle.apiAnswered.contains(p) ? Verdict.KNOWN
            : Verdict.UNKNOWN);
        expected.put("coordinator", topology);
        expected.put("members", topology);
        expected.put("playback", shared);
        expected.put("source", shared);
        expected.put("track", shared);
        expected.put("volume", rendering);
        expected.put("muted", rendering);
        expected.put("fixedVolume", rendering);
        expected.put("favourite", favourite(c, uri, media));
        expected.put("item", media);
        expected.put("streamTitle", title(c, uri, media));
        expected.put("art", shared);
        // one rule for every report: an offline or refusing room stands by nothing it plays, whoever leads it
        if (Judge.unusable(state)) {
            STOOD_BY_BY_NOBODY.forEach(member -> expected.put(member, Verdict.UNKNOWN));
        }
        if (run.judge.leaderUnusable(World.roomKey(p), state)) {
            SHARED.forEach(member -> expected.put(member, Verdict.UNKNOWN));
        }
        claims.expect(state, "rooms/" + World.roomKey(p), expected);
        Reality.atAQuietPoint(run, p, c, state, expected);
    }

    private static int leader(int p, RoomState state) {
        for (int n = 1; n <= World.PLAYERS; n++) {
            if (World.roomKey(n).equals(state.coordinator())) {
                return n;
            }
        }
        return p;
    }

    /**
     * "A group's shared members while a change of grouping may have been"; a member takes the coordinator's, and needs
     * its own transport only where its last word contradicts. A room that leads itself by its own transport needs that
     * alone.
     */
    private Verdict shared(int p, int c, Verdict topology) {
        Verdict led = run.oracle.of(Oracle.Svc.AV, c);
        Verdict shared = c != p ? topology.and(led) : led;
        // "while the topology and a player's own transport disagree about who leads, or the coordinator itself says it
        // follows another, they are unknown". The member's last word counts whether or not its transport has been lost
        // since: two words differ and it cannot be asked again yet. One that agrees, or none, leaves the coordinator's
        if (contradicts(p, c)) {
            shared = shared.and(Verdict.UNKNOWN);
        }
        String headSaid = run.oracle.heardUri.get(c);
        if (c != p && headSaid != null && headSaid.startsWith("x-rincon:")) {
            shared = shared.and(Verdict.UNKNOWN);
        }
        // "A member with a usable player is known through its coordinator": of one not yet usable, and not yet said
        // offline, nothing is promised. It ends with its first answer, or with its being said offline
        if (c != p && !run.oracle.players.usable(p)) {
            shared = shared.and(Verdict.either("a member whose player is not yet usable"));
        }
        return shared;
    }

    private boolean contradicts(int p, int c) {
        String said = run.oracle.heardUri.get(p);
        if (said == null) {
            return false;
        }
        return c == p ? said.startsWith("x-rincon:") : !("x-rincon:" + FakeIds.PLAYERS.get(c - 1)).equals(said);
    }

    private static boolean queue(String uri) {
        return uri != null && uri.startsWith("x-rincon-queue:");
    }

    private Verdict media(int c, String uri, Verdict shared) {
        boolean unsaid = uri == null || queue(uri) && (!run.oracle.originHeard.containsKey(c)
            || run.oracle.originLost.contains(c));
        if (queue(uri) && run.oracle.reads.originEither.contains(c)) {
            return shared.and(Verdict.either("a queue named just as its player became usable"));
        }
        return shared.and(unsaid ? Verdict.UNKNOWN : Verdict.KNOWN);
    }

    private Verdict favourite(int c, String uri, Verdict media) {
        // a queue filled from nothing has no favourite whatever the list holds; one filled from a container has
        // the one the list says, so it needs the list
        boolean blank = uri != null && uri.isEmpty() || queue(uri) && "".equals(run.oracle.originHeard.get(c));
        // "two or more favourites in the list held that play from one address are never told apart"
        if (run.oracle.twinHeld && World.RADIO.equals(uri)) {
            return media.and(Verdict.UNKNOWN);
        }
        return media.and(blank ? Verdict.KNOWN : favouritesVerdict(run.oracle));
    }

    static Verdict favouritesVerdict(Oracle oracle) {
        return oracle.favouritesRead ? oracle.of(Oracle.Svc.CD, 0) : Verdict.UNKNOWN;
    }

    private Verdict title(int c, String uri, Verdict media) {
        boolean live = uri != null && (uri.startsWith("x-sonosapi-") || uri.startsWith("http"));
        Verdict title = run.oracle.title(c);
        return live ? media.and(title) : media;
    }
}
