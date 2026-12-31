package org.gregochr.home.sonos.state.model;

import java.net.ConnectException;
import java.net.http.HttpRequest;
import java.net.http.HttpTimeoutException;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.HashMap;
import java.util.Map;

/** SUBSCRIBE, renewal and UNSUBSCRIBE: what a speaker grants, and what the model is told of it. */
final class Grants {

    private final World world;
    private final Loop loop;
    private final Run run;
    private final Wire wire;
    private final Map<Oracle.Key, Integer> renewTimeouts = new HashMap<>();

    Grants(World world, Loop loop, Run run, Wire wire) {
        this.world = world;
        this.loop = loop;
        this.run = run;
        this.wire = wire;
    }

    void forget() {
        renewTimeouts.clear();
    }

    private World.Gena answerFor(World.Speaker s, Oracle.Svc svc) {
        if (!s.present) {
            return World.Gena.UNREACHABLE;
        }
        return switch (s.mode) {
            case SILENT, CONNECT_TIMEOUT -> World.Gena.TIMEOUT;
            case REFUSED -> World.Gena.UNREACHABLE;
            case DISABLED -> World.Gena.DISABLED;
            case OK -> {
                Deque<World.Gena> queued = s.answers.get(svc);
                yield queued == null || queued.isEmpty() ? World.Gena.OK : queued.poll();
            }
        };
    }

    private static boolean grants(World.Gena answer) {
        return answer == World.Gena.OK || answer == World.Gena.SHORT || answer == World.Gena.MUTE
            || answer == World.Gena.NEW_SID;
    }

    private static long lease(World.Gena answer) {
        return answer == World.Gena.SHORT ? 120 : 1800;
    }

    private static FakeHttp.Answer held(String sid, long lease) {
        return new FakeHttp.Answer(200, Map.of("SID", sid, "TIMEOUT", "Second-" + lease), "");
    }

    FakeHttp.Answer subscribe(World.Speaker s, HttpRequest request) {
        Oracle.Svc svc = World.service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String callback = request.headers().firstValue("CALLBACK").orElseThrow();
        String token = callback.substring(callback.indexOf("/notify/") + "/notify/".length(), callback.length() - 1);
        // it subscribes only where it holds none, so whatever stood for this source is gone; one whose entry was
        // dropped before it got here says nothing of the source at all
        boolean asked = run.service.seams.current(token);
        // the restart the service knew of when it asked: an entry begun under another is dropped with its player
        long begunUnder = run.service.link.transport().topology().stream().flatMap(t -> t.players().stream())
            .filter(x -> Wiring.number(x.id()) == s.number).mapToLong(x -> x.bootSeq()).findFirst().orElse(-1);
        if (asked) {
            world.oracle.subscribing(key);
        }
        run.hook("subscribe sent " + key);
        World.Gena answer = answerFor(s, svc);
        long sentAt = loop.nanos();
        if (answer == World.Gena.LATE) {
            loop.advance(Duration.ofSeconds(4));
            answer = World.Gena.OK;
        }
        long lease = lease(answer);
        World.SpeakerSub granted = grants(answer) ? grant(s, svc, token, answer) : null;
        run.hook("subscribe answered " + key);
        world.log("SUBSCRIBE " + key + " -> " + answer + (granted == null ? "" : " " + granted.sid));
        boolean told = asked && run.service.seams.current(token);
        if (granted == null) {
            if (told) {
                world.oracle.refusedSubscribe.add(key);
            }
            failedCall(s, answer);
            return refusal(answer);
        }
        if (told) {
            world.oracle.granted(key, token, granted.sid, lease, sentAt);
            world.oracle.subs.get(key).boot = begunUnder;
        }
        return held(granted.sid, lease);
    }

    private World.SpeakerSub grant(World.Speaker s, Oracle.Svc svc, String token, World.Gena answer) {
        s.subs.removeIf(old -> old.token.equals(token));
        World.SpeakerSub granted = new World.SpeakerSub(svc, token, "uuid:S" + (++world.sids));
        granted.expires = loop.nanos() + lease(answer) * World.SECOND;
        s.subs.add(granted);
        if (answer != World.Gena.MUTE) {
            wire.notify(s, granted, true);
        }
        return granted;
    }

    /** A subscription the speaker did not answer is a failed call too: the run of answered ones ends with it. */
    private void failedCall(World.Speaker s, World.Gena answer) {
        if (answer == World.Gena.UNREACHABLE || answer == World.Gena.TIMEOUT) {
            world.called(s.number, answer == World.Gena.UNREACHABLE ? World.Mode.REFUSED : World.Mode.SILENT);
        }
    }

    private static FakeHttp.Answer refusal(World.Gena answer) {
        switch (answer) {
            case TIMEOUT, TIMEOUT_TWICE -> throw World.fail(new HttpTimeoutException("silent"));
            case UNREACHABLE -> {
                throw World.fail(new ConnectException("refused"));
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

    /** How the speaker takes a renewal of a subscription it may no longer hold. */
    private World.Gena renewal(World.Speaker s, Oracle.Svc svc) {
        World.Gena answer = answerFor(s, svc);
        if (answer == World.Gena.LATE) {
            loop.advance(Duration.ofSeconds(400));
            answer = World.Gena.OK;
        }
        if (answer == World.Gena.TIMEOUT_TWICE) {
            s.answers.computeIfAbsent(svc, x -> new ArrayDeque<>()).addFirst(World.Gena.TIMEOUT);
            answer = World.Gena.TIMEOUT;
        }
        return answer;
    }

    FakeHttp.Answer renew(World.Speaker s, HttpRequest request) {
        Oracle.Svc svc = World.service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String sid = request.headers().firstValue("SID").orElseThrow();
        long sentAt = loop.nanos();
        run.hook("renewal sent " + key);
        World.Gena answer = renewal(s, svc);
        World.SpeakerSub sub = s.subs.stream().filter(held -> held.sid.equals(sid)).findFirst().orElse(null);
        if (sub == null && answer != World.Gena.TIMEOUT && answer != World.Gena.UNREACHABLE) {
            answer = World.Gena.PRECONDITION;
        }
        long lease = lease(answer);
        boolean granted = grants(answer);
        String next = sid;
        if (granted) {
            next = renewed(s, sub, answer);
        } else if (sub != null && answer != World.Gena.TIMEOUT) {
            s.subs.remove(sub);
        }
        run.hook("renewal answered " + key);
        world.log("RENEW " + key + " " + sid + " -> " + answer + (granted ? " " + next : ""));
        if (granted) {
            renewTimeouts.remove(key);
            world.oracle.renewed(key, sid, next, lease, sentAt);
            return held(next, lease);
        }
        notRenewed(key, sid, answer);
        failedCall(s, answer);
        return refusal(answer);
    }

    private String renewed(World.Speaker s, World.SpeakerSub sub, World.Gena answer) {
        sub.expires = loop.nanos() + lease(answer) * World.SECOND;
        if (answer == World.Gena.NEW_SID) {
            sub.sid = "uuid:S" + (++world.sids);
            sub.seq = 0;
            wire.notify(s, sub, true);
        }
        return sub.sid;
    }

    private void notRenewed(Oracle.Key key, String sid, World.Gena answer) {
        Oracle.Sub held = world.oracle.subs.get(key);
        boolean ours = held != null && held.sid.equals(sid);
        if (answer == World.Gena.TIMEOUT) {
            // ruling 1: the first one ends nothing
            if (renewTimeouts.merge(key, 1, Integer::sum) >= 2 && ours) {
                renewTimeouts.remove(key);
                world.oracle.ended(key, "renewal given up");
            }
            return;
        }
        renewTimeouts.remove(key);
        if (ours) {
            world.oracle.ended(key, "renewal failed " + answer);
        }
    }
    FakeHttp.Answer unsubscribe(World.Speaker s, HttpRequest request) {
        Oracle.Svc svc = World.service(request);
        Oracle.Key key = new Oracle.Key(s.number, svc);
        String sid = request.headers().firstValue("SID").orElseThrow();
        // the service lets go of it whether or not the speaker hears of that
        world.oracle.unsubscribed(key, sid);
        if (!s.present || s.mode != World.Mode.OK) {
            throw World.fail(new ConnectException("refused"));
        }
        s.subs.removeIf(was -> was.sid.equals(sid));
        world.log("UNSUBSCRIBE " + key + " " + sid);
        return World.ok("");
    }
}
