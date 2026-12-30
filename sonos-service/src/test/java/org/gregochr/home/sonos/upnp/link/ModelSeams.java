package org.gregochr.home.sonos.upnp.link;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.http.HttpClient;
import java.util.Optional;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.Supplier;

import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.platform.core.http.DeadlineExchange;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.PlayerStatus;

/**
 * The few things a model run needs of the link that no other caller does: the two HTTP clients swapped for one of
 * the test's own (the only network), a NOTIFY handed in as the listener hands it, and a listener queue small enough
 * to overflow. Reflection, so that production code has no seam for it, and nothing here names a class that main lacks.
 */
public final class ModelSeams {

    private static final long MAX_BODY = 2L * 1024 * 1024;

    private final SonosLink link;

    private ModelSeams(SonosLink link) {
        this.link = link;
    }

    /** Puts {@code network} where the link's SOAP and GENA clients were; call before {@code start()}. */
    public static ModelSeams over(SonosLink link, Supplier<HttpClient> network) {
        ModelSeams seams = new ModelSeams(link);
        Object core = get(link, "core");
        Object eventing = get(link, "eventing");
        swap(get(core, "speaker"), network.get());
        swap(get(eventing, "gena"), network.get());
        return seams;
    }

    /** A NOTIFY that has passed the listener's checks. */
    public void deliver(String token, String sid, long seq, String body) {
        ((SubscriptionManager) get(get(link, "eventing"), "subscriptions")).deliver(token,
            new Lane.Event(sid, seq, body));
    }

    /** Lets the listener hub hold this many calls before it drops one. */
    public void hubCapacity(int capacity) {
        set(get(get(get(link, "core"), "hub"), "queue"), "capacity", capacity);
    }

    private static void swap(Object client, HttpClient network) {
        ((HttpClient) get(client, "http")).close();
        set(client, "http", network);
        set(client, "exchange", new DeadlineExchange(network, MAX_BODY));
    }

    /** For reading a fault by hand only: what the sources ask to have read, and what they take for live. */
    public static void logAsks(SonosLink link, java.util.function.Consumer<String> log) {
        Object sources = get(get(link, "core"), "sources");
        @SuppressWarnings("unchecked")
        java.util.function.Consumer<LinkKey> ask = (java.util.function.Consumer<LinkKey>) get(sources, "ask");
        java.util.function.Consumer<LinkKey> logged = key -> {
            log.accept("asks " + key.service() + " p" + (FakeIds.PLAYERS.indexOf(key.player().uuid()) + 1));
            ask.accept(key);
        };
        set(sources, "ask", logged);
    }

    /** A sweep's check of one player, asked as the sweep's thread would between two turns of the listeners. */
    public void check(PlayerId player) {
        Object checks = get(get(link, "recovery"), "checks");
        try {
            Method ask = checks.getClass().getDeclaredMethod("askAtOnce", PlayerId.class);
            ask.setAccessible(true);
            ask.invoke(checks, player);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static Field field(Object owner, String name) throws NoSuchFieldException {
        Field field = owner.getClass().getDeclaredField(name);
        field.setAccessible(true);
        return field;
    }

    private static Object get(Object owner, String name) {
        try {
            return field(owner, name).get(owner);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    private static void set(Object owner, String name, Object value) {
        try {
            field(owner, name).set(owner, value);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /**
     * Tells every change of what is held of a player's health as it is made, ahead of the service's own listener. A
     * head whose status is not of this shape is one the model cannot read.
     */
    @SuppressWarnings("unchecked")
    public void observeStatus(BiConsumer<PlayerId, PlayerStatus> observer) {
        Object players = get(get(link, "core"), "health");
        Consumer<PlayerId> original = (Consumer<PlayerId>) get(players, "changed");
        Consumer<PlayerId> observed = player -> {
            observer.accept(player, link.transport().status(player));
            original.accept(player);
        };
        set(players, "changed", observed);
    }

    /** The player the link takes the household's two sources from, by its own older rule. */
    @SuppressWarnings("unchecked")
    public Optional<PlayerId> anchor() {
        Object core = get(link, "core");
        try {
            Method anchor = core.getClass().getDeclaredMethod("anchorId");
            anchor.setAccessible(true);
            return (Optional<PlayerId>) anchor.invoke(core);
        } catch (ReflectiveOperationException e) {
            throw new IllegalStateException(e);
        }
    }

    /** For reading a fault by hand only, never judged: what the link holds of a speaker's sources. */
    public String sources(PlayerId player) {
        LinkCore core = (LinkCore) get(link, "core");
        StringBuilder text = new StringBuilder();
        for (EventService service : EventService.values()) {
            LinkKey key = new LinkKey(player, service);
            text.append(' ').append(service).append(core.sources.live(key) ? "+live" : "-live")
                .append(core.sources.unheard(key) ? "+unheard" : "");
        }
        return text.toString();
    }
}
