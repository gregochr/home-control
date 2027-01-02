package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.net.InetAddress;
import java.util.ArrayList;
import java.util.Comparator;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CountDownLatch;
import java.util.function.BooleanSupplier;

import org.gregochr.home.platform.core.testing.Eventually;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeSpeaker;
import org.gregochr.home.sonos.testing.Fixtures;
import org.gregochr.home.sonos.testing.RawHttp;

/**
 * The first event of each subscription a {@link FakeSpeaker} grants, which a real speaker sends at once and which says
 * everything. By default they are sent one at a time, each left to have its effect.
 *
 * <p>Two of them ask for something: the grouping's for the grouping, the favourites' for the favourites. With
 * {@link #answerLast} the speaker's next answer to one of those two is kept back: its event is sent first, the others
 * only once the speaker is holding that request, and the answer goes out only once the speaker has had the other
 * request and nothing but the held one is still running. So it arrives after whatever the other was answered.
 */
final class FirstEvents {

    private static final Map<EventService, String> BODIES = Map.of(EventService.ZONE_GROUP_TOPOLOGY, "zonegroup",
        EventService.CONTENT_DIRECTORY, "contentdirectory", EventService.AV_TRANSPORT, "lastchange",
        EventService.RENDERING_CONTROL, "lastchange");

    private final int port;
    private final Runnable idle;
    private final BooleanSupplier onlyOneRunning;
    private final Map<FakeSpeaker, Integer> seen = new LinkedHashMap<>();
    private FakeSpeaker held;
    private String heldAction;
    private EventService askingFirst = EventService.ZONE_GROUP_TOPOLOGY;
    private FakeSpeaker.Answer heldAnswer;
    private int answeredLast;

    /**
     * @param port           where the link takes events
     * @param idle           waits until nothing the link set going is still running
     * @param onlyOneRunning whether exactly one thing the link set going is still running
     */
    FirstEvents(int port, Runnable idle, BooleanSupplier onlyOneRunning) {
        this.port = port;
        this.idle = idle;
        this.onlyOneRunning = onlyOneRunning;
    }

    /** Sends the events of this speaker's subscriptions too. */
    void of(FakeSpeaker speaker) {
        seen.put(speaker, 0);
    }

    /**
     * From now on, in each round of events, this speaker's next answer to {@code action} ({@code GetZoneGroupState} or
     * {@code Browse}) is kept back until the round has had its effect.
     */
    void answerLast(FakeSpeaker speaker, String action, FakeSpeaker.Answer answer) {
        held = speaker;
        heldAction = action;
        heldAnswer = answer;
        askingFirst = "Browse".equals(action) ? EventService.CONTENT_DIRECTORY : EventService.ZONE_GROUP_TOPOLOGY;
    }

    /** In how many rounds the kept-back answer went out after the other request had been made and dealt with. */
    int answeredLast() {
        return answeredLast;
    }

    /** Sends the event of every subscription granted since the last, and of those they lead to, up to a limit. */
    void deliver(int endless) {
        for (List<FakeSpeaker.Recorded> round = granted(); !round.isEmpty() && requests() <= endless;
                round = granted()) {
            if (held == null) {
                round.forEach(subscribed -> {
                    send(subscribed);
                    idle.run();
                });
            } else {
                sendKeepingOneBack(round, endless);
            }
        }
    }

    private void sendKeepingOneBack(List<FakeSpeaker.Recorded> round, int endless) {
        String other = "Browse".equals(heldAction) ? "GetZoneGroupState" : "Browse";
        CountDownLatch gate = held.gate();
        long keptBack = asked(heldAction);
        long others = asked(other);
        held.once(heldAction, new FakeSpeaker.Held(gate, heldAnswer));
        // the round is sorted: the event that asks for what is kept back comes first, if the round has it
        FakeSpeaker.Recorded first = round.getFirst();
        boolean has = first.path().equals(GenaClient.path(askingFirst));
        boolean holding = has && send(first) == 200;
        if (holding) {
            Eventually.await("the request to be kept back",
                () -> asked(heldAction) > keptBack || requests() > endless);
        }
        boolean otherAsks = sendAll(has ? round.subList(1, round.size()) : round);
        if (holding && otherAsks) {
            Eventually.await("the other request to be made and dealt with",
                () -> asked(other) > others && onlyOneRunning.getAsBoolean() || requests() > endless);
            answeredLast++;
        }
        gate.countDown();
        idle.run();
    }

    /** Sends each event, and says whether the link took one that has it ask for the grouping or the favourites. */
    private boolean sendAll(List<FakeSpeaker.Recorded> events) {
        boolean asks = false;
        for (FakeSpeaker.Recorded event : events) {
            boolean taken = send(event) == 200;
            asks |= taken && (event.path().equals(GenaClient.path(EventService.ZONE_GROUP_TOPOLOGY))
                || event.path().equals(GenaClient.path(EventService.CONTENT_DIRECTORY)));
        }
        return asks;
    }

    private long asked(String action) {
        return held.requests().stream()
            .filter(request -> request.soapAction() != null && request.soapAction().endsWith("#" + action + "\""))
            .count();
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
        granted.sort(Comparator.comparing(request -> !request.path().equals(GenaClient.path(askingFirst))));
        return granted;
    }

    /** Sends a subscription's first event and returns what the link answered. */
    private int send(FakeSpeaker.Recorded subscribed) {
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
            return status;
        }
    }
}
