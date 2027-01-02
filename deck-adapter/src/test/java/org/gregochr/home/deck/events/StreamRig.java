package org.gregochr.home.deck.events;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.UnaryOperator;

import org.gregochr.home.platform.client.follow.LoopBench;
import org.gregochr.home.platform.client.follow.StreamHandler;
import org.gregochr.home.platform.client.follow.StreamSettings;
import org.gregochr.home.platform.core.time.Waiter;

/** The follower and the deck's half together, as the adapter wires them, against a fake event server. */
final class StreamRig extends LoopBench {

    /** The deck buttons' client id: the only one whose failed commands the mirror keeps. */
    static final String CLIENT_ID = "deck";
    private static final int MAX_RESOURCES = 1_000;

    final List<ServiceName> announced = new CopyOnWriteArrayList<>();
    final Mirror mirror;
    final ServiceName service;

    static StreamRig hue() throws IOException {
        return new StreamRig(ServiceName.HUE, hueSettings());
    }

    /** A Hue rig whose headers timeout is 300 ms real time, for the tests that wait it out. */
    static StreamRig hueShortHeaders() throws IOException {
        return new StreamRig(ServiceName.HUE, shortTimeouts(Duration.ofMillis(300), 1_048_576L));
    }

    static StreamRig sonos() throws IOException {
        return new StreamRig(ServiceName.SONOS, hueSettings());
    }

    StreamRig(ServiceName service, StreamSettings settings) throws IOException {
        this(service, settings, UnaryOperator.identity());
    }

    /** As above, but the loop is pointed at the server's address as changed by {@code target}. */
    StreamRig(ServiceName service, StreamSettings settings, UnaryOperator<URI> target) throws IOException {
        this(service, settings, target, null, () -> { });
    }

    StreamRig(ServiceName service, StreamSettings settings, UnaryOperator<URI> target, Waiter custom,
            Runnable beforeTail) throws IOException {
        this.service = service;
        this.mirror = new Mirror(service, MAX_RESOURCES, changed -> {
            announced.add(changed);
            told();
        });
        StreamHandler feed = new MirrorFeed(mirror, CLIENT_ID);
        follow(MirrorFeed.stream(service, target.apply(server.eventsUri())), settings, custom, beforeTail, feed,
            null);
    }
}
