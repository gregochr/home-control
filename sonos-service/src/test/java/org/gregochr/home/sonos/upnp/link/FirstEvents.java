package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RawHttp;

/**
 * The first event of each subscription a {@link FakeSpeaker} grants, which a real speaker sends at once and which says
 * everything. They are sent one at a time, each left to have its effect.
 */
final class FirstEvents {

    private static final Map<EventService, String> BODIES = Map.of(EventService.ZONE_GROUP_TOPOLOGY, "zonegroup",
        EventService.CONTENT_DIRECTORY, "contentdirectory", EventService.AV_TRANSPORT, "lastchange",
        EventService.RENDERING_CONTROL, "lastchange");

    private final int port;
    private final Runnable idle;
    private final Map<FakeSpeaker, Integer> seen = new LinkedHashMap<>();

    /**
     * @param port where the link takes events
     * @param idle waits until nothing the link set going is still running
     */
    FirstEvents(int port, Runnable idle) {
        this.port = port;
        this.idle = idle;
    }

    /** Sends the events of this speaker's subscriptions too. */
    void of(FakeSpeaker speaker) {
        seen.put(speaker, 0);
    }

    /** Sends the event of every subscription granted since the last, and of those they lead to, up to a limit. */
    void deliver(int endless) {
        for (List<FakeSpeaker.Recorded> round = granted(); !round.isEmpty() && requests() <= endless;
                round = granted()) {
            round.forEach(subscribed -> {
                send(subscribed);
                idle.run();
            });
        }
    }

    int requests() {
        return seen.keySet().stream().mapToInt(speaker -> speaker.requests().size()).sum();
    }

    private List<FakeSpeaker.Recorded> granted() {
        List<FakeSpeaker.Recorded> granted = new ArrayList<>();
        seen.replaceAll((speaker, before) -> {
            List<FakeSpeaker.Recorded> all = speaker.requests();
            all.subList(before, all.size()).stream()
                .filter(request -> "SUBSCRIBE".equals(request.method()) && request.headers().containsKey("callback"))
                .forEach(granted::add);
            return all.size();
        });
        return granted;
    }

    /** Sends a subscription's first event. */
    private void send(FakeSpeaker.Recorded subscribed) {
        EventService service = List.of(EventService.values()).stream()
            .filter(candidate -> subscribed.path().equals(GenaClient.path(candidate))).findFirst().orElseThrow();
        String body = Fixtures.text("propertyset/propertyset-" + BODIES.get(service) + ".xml").strip();
        String callback = subscribed.headers().get("callback");
        try (RawHttp http = new RawHttp(port)) {
            int status = http.send(RawHttp.request("NOTIFY",
                callback.substring(callback.indexOf("/notify/"), callback.length() - 1),
                "Host: " + InetAddress.getLoopbackAddress().getHostAddress() + ":" + port, "NT: upnp:event",
                "NTS: upnp:propchange", "SID: uuid:FAKE-SID-1", "SEQ: 0", "Content-Length: " + body.length())
                + body).status();
            // 412: the link has given the subscription up already, as it may before a real speaker's event arrives
            assertThat(status).isIn(200, 412);
        }
    }
}
