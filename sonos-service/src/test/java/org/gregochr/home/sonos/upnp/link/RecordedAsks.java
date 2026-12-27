package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CopyOnWriteArrayList;

import org.gregochr.home.sonos.device.PlayerId;

/** Records what health asks of the checks. */
final class RecordedAsks implements HealthWatcher {

    final List<String> calls = new CopyOnWriteArrayList<>();

    /** Run at each request for a check, before it returns: what happens while health is asking. */
    Runnable whenAsked = () -> { };

    @Override
    public void ask(PlayerId player) {
        whenAsked.run();
        calls.add("ask");
    }

    @Override
    public void askAtOnce(PlayerId player) {
        calls.add("at once");
    }

    @Override
    public void turned(PlayerId player) {
        calls.add("turned");
    }

    @Override
    public void forgotten(PlayerId player) {
        calls.add("forgotten " + player.hashed());
    }
}
