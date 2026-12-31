package org.gregochr.home.sonos.state.model;

import java.time.Duration;
import java.util.List;

import org.gregochr.home.sonos.testing.SoapAnswers;

/** NOTIFY: what the speakers send, and what becomes of it on the way. */
final class Wire {

    private final World world;
    private final Loop loop;
    private final Run run;

    Wire(World world, Loop loop, Run run) {
        this.world = world;
        this.loop = loop;
        this.run = run;
    }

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
    void notify(World.Speaker s, World.SpeakerSub sub, boolean whole) {
        if (sub.expires < loop.nanos()) {
            return;
        }
        // the first event of a subscription says everything, whatever prompted it
        boolean everything = whole || sub.seq == 0;
        World.Event event = sub.svc == Oracle.Svc.AV && everything
            ? new World.Event(world.uri(s), Bodies.enqueued(s), false) : new World.Event(null, null, false);
        String body = switch (sub.svc) {
            case AV -> transport(s, everything);
            case RC -> rendering(s, everything);
            case ZGT -> property("ZoneGroupState", "<ZoneGroupState/>");
            case CD -> property("ContainerUpdateIDs", "FV:2," + (world.sids + 1));
        };
        world.wire.add(new World.Notify(new Oracle.Key(s.number, sub.svc), sub, sub.sid, sub.seq, body, event));
        sub.seq = sub.seq == 4_294_967_295L ? 1 : sub.seq + 1;
    }

    private String transport(World.Speaker s, boolean whole) {
        StringBuilder v = new StringBuilder(variable("TransportState", s.playing ? "PLAYING" : "PAUSED_PLAYBACK"));
        if (whole) {
            v.append(variable("AVTransportURI", world.uri(s)))
                .append(variable("CurrentTrackURI", World.HTTP))
                .append(variable("CurrentTrackMetaData", Bodies.didl("Track")))
                .append(variable("AVTransportURIMetaData", Bodies.didl("Station")))
                .append(variable("EnqueuedTransportURI", Bodies.enqueued(s)));
        }
        return lastChange("AVT", v.toString());
    }

    private static String rendering(World.Speaker s, boolean whole) {
        return lastChange("RCS", "<Volume channel=\"Master\" val=\"" + s.volume + "\"/>"
            + "<Mute channel=\"Master\" val=\"" + (s.muted ? 1 : 0) + "\"/>"
            + (whole ? "<OutputFixed val=\"0\"/>" : ""));
    }

    /** A change on a service of a speaker: every subscriber is told. */
    void changed(World.Speaker s, Oracle.Svc svc, boolean whole) {
        // a player that refuses its API's calls still sends its events
        if (!s.present) {
            return;
        }
        // one that cannot be called may still send; where it does not, its SEQ goes on all the same
        if ((s.mode == World.Mode.REFUSED || s.mode == World.Mode.SILENT) && !stillSends(s)) {
            s.subs.stream().filter(sub -> sub.svc == svc && sub.seq > 0).forEach(sub -> sub.seq++);
            return;
        }
        for (World.SpeakerSub sub : s.subs) {
            if (sub.svc == svc) {
                notify(s, sub, whole);
            }
        }
    }

    private boolean stillSends(World.Speaker s) {
        return (loop.nanos() / Duration.ofMinutes(10).toNanos() + s.number) % 2 == 0;
    }

    /** The oldest NOTIFY of the subscription the number picks arrives, is lost, or arrives unreadable. */
    void deliver(int pick, boolean lose, boolean garble) {
        if (world.wire.isEmpty()) {
            return;
        }
        List<World.SpeakerSub> waiting = world.wire.stream().map(World.Notify::sub).distinct().toList();
        World.SpeakerSub sub = waiting.get(Math.floorMod(pick, waiting.size()));
        World.Notify next = world.wire.stream().filter(n -> n.sub() == sub).findFirst().orElseThrow();
        world.wire.remove(next);
        disturb(pick, next);
        World.Speaker s = world.speaker(next.key().player());
        // one already on its way arrives however the player answers calls: only one gone from the network sends none
        if (lose || !s.present) {
            world.log("NOTIFY lost " + next.key() + " seq " + next.seq());
            return;
        }
        world.log("NOTIFY " + next.key() + " " + next.sid() + " seq " + next.seq() + (garble ? " garbled" : ""));
        World.Event event = garble ? new World.Event(null, null, true) : next.event();
        if (event.uri() != null) {
            world.toldOfMedia(next.key().player());
        }
        world.oracle.notified(next.key(), sub.token, next.sid(), next.seq(), event);
        run.service.seams.deliver(sub.token, next.sid(), next.seq(), garble ? "<e:propertyset" : next.body());
    }

    private void disturb(int pick, World.Notify next) {
        if (Math.floorMod(pick, 23) == 7) {
            // it comes again later, by then a duplicate and, behind others, an old one
            world.wire.add(next);
        }
        if (Math.floorMod(pick, 97) == 11) {
            // near the end of the count: the next is a gap, and the one after it the wrap to 1, which is none
            next.sub().seq = 4_294_967_295L;
        }
    }
}
