package org.gregochr.home.sonos.upnp.link;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.net.http.HttpClient;
import java.util.Deque;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.Set;
import java.util.function.BiConsumer;
import java.util.function.Consumer;
import java.util.function.LongSupplier;
import java.util.function.Supplier;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.Losses;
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
        try {
            // the run tells a full read from a command's by this name in the stack
            Class.forName("org.gregochr.home.sonos.upnp.link.FullReads", false, ModelSeams.class.getClassLoader());
        } catch (ClassNotFoundException e) {
            oldHead(e.toString());
        }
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

    /** Whether player health tracks a player, which it does only once it has heard a grouping that names it. */
    public boolean tracks(PlayerId player) {
        return ((PlayerHealth) get(get(link, "core"), "health")).tracks(player);
    }

    /** Whether health was told of none of the players in the grouping the link holds. */
    public boolean tracksNobodyOfItsGrouping() {
        LinkCore core = (LinkCore) get(link, "core");
        TopologyCache cache = (TopologyCache) get(core, "cache");
        return cache.current().map(topology -> topology.players().stream().noneMatch(player -> tracks(player.id())))
            .orElse(false);
    }

    /** Tells of every call the listener hub's queue drops, as it is dropped and ahead of what the hub does. */
    public void observeDrops(Runnable drop) {
        Object queue = get(get(get(link, "core"), "hub"), "queue");
        Runnable overflow = (Runnable) get(queue, "overflow");
        set(queue, "overflow", (Runnable) () -> {
            drop.run();
            overflow.run();
        });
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

    /**
     * Runs {@code between} each time a full read's loss of a household source has been found to count (the link has
     * just asked who the anchor is) and is not yet counted, as another thread could: the link holds no lock there. A
     * head without that decision has no such place.
     */
    @SuppressWarnings("unchecked")
    public void whereALossIsDecided(Runnable between) {
        Object sources = get(get(link, "core"), "sources");
        Supplier<Optional<PlayerId>> original;
        try {
            original = (Supplier<Optional<PlayerId>>) field(sources, "anchor").get(sources);
        } catch (ReflectiveOperationException e) {
            oldHead(e.toString());
            return;
        }
        Supplier<Optional<PlayerId>> hooked = () -> {
            Optional<PlayerId> answer = original.get();
            boolean deciding = StackWalker.getInstance().walk(frames -> {
                List<StackWalker.StackFrame> all = frames.toList();
                // asked by counts itself: a report's look at the leases asks who the anchor is too, and is no decision
                return all.stream().filter(frame -> frame.getClassName().endsWith(".Sources")).findFirst()
                    .filter(frame -> frame.getMethodName().equals("counts")).isPresent()
                    && all.stream().anyMatch(frame -> frame.getClassName().endsWith(".FullReads"));
            });
            // a sweep counts a loss under the lock of the subscriptions, which no other thread's work gets past
            Object book = get(get(get(link, "eventing"), "subscriptions"), "book");
            if (deciding && !Thread.holdsLock(sources) && !Thread.holdsLock(book)) {
                between.run();
            }
            return answer;
        };
        set(sources, "anchor", hooked);
    }

    /**
     * Whether the link still holds the entry a callback token was made for. A SUBSCRIBE can reach the network after
     * its entry was dropped and another granted: what comes of it says nothing of the grant that is held.
     */
    public boolean current(String token) {
        return ((SubscriptionManager) get(get(link, "eventing"), "subscriptions")).lookup(token).isPresent();
    }

    /** A seam that is not there is a fault of the harness, unless the run says it is over an older head. */
    private static void oldHead(String missing) {
        if (!Boolean.getBoolean("model.oldhead")) {
            throw new IllegalStateException("the model cannot find its seam: " + missing);
        }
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

    private static final long SECOND = 1_000_000_000L;

    private final Map<Object, Integer> failures = new HashMap<>();
    private final Map<Object, long[]> due = new HashMap<>();
    private final Map<Object, Optional<PlayerId>> anchorThen = new HashMap<>();
    private String tooLong;

    /**
     * Watches the link's retries of failed reads, through the two maps it holds them in. The wait is worked out here
     * (ADR-0045: "1 s, then doubled for each failure in a row, up to the sweep; an answer starts it over"), not taken
     * from the link.
     */
    public void observeRetries(LongSupplier nanos, long sweepNanos) {
        Object core = get(link, "core");
        // a head from before failed reads were asked again holds none: nothing is excused there
        if (java.util.Arrays.stream(core.getClass().getDeclaredFields()).noneMatch(f -> f.getName().equals("again"))) {
            oldHead("no retries of failed reads");
            return;
        }
        Object again = get(core, "again");
        if (java.util.Arrays.stream(again.getClass().getDeclaredFields()).noneMatch(f -> f.getName().equals("waits"))) {
            oldHead("no waits of failed reads");
            return;
        }
        set(again, "waits", new HashMap<Object, Object>() {
            @Override
            public Object put(Object source, Object wait) {
                failures.merge(source, 1, Integer::sum);
                anchorThen.put(source, anchor());
                return super.put(source, wait);
            }

            @Override
            public Object remove(Object source) {
                failures.remove(source);
                return super.remove(source);
            }
        });
        set(again, "waiting", new HashMap<Object, Object>() {
            @Override
            public Object put(Object source, Object ask) {
                long wait = ((java.time.Duration) ModelSeams.get(ask, "wait")).toNanos();
                long bound = Math.min(sweepNanos, SECOND << Math.min(failures.getOrDefault(source, 1) - 1, 9));
                if (wait > bound) {
                    tooLong = source + " waits " + wait / SECOND + " s after " + failures.get(source) + " failures";
                }
                due.put(source, new long[] {nanos.getAsLong() + wait, wait});
                anchorThen.put(source, anchor());
                return super.put(source, ask);
            }

            @Override
            public boolean remove(Object source, Object ask) {
                boolean removed = super.remove(source, ask);
                if (removed) {
                    due.remove(source);
                }
                return removed;
            }
        });
    }

    /** A retry that was asked for later than the failures in a row allow, if there has been one. */
    public Optional<String> retryTooLong() {
        return Optional.ofNullable(tooLong);
    }

    /**
     * Whether a retry of the household source is still to come, asked while the anchor was the one it is now: one
     * that moved since is asked at once, and that answer, not the retry, is what was due.
     */
    public boolean retryPending(EventService source, long now, long callTimeoutNanos) {
        long[] at = due.get(source);
        return at != null && now <= at[0] + callTimeoutNanos && anchor().equals(anchorThen.get(source));
    }

    /** How long the retry still to come was set to wait, or nothing when none is. */
    public long pendingWait(EventService source, long now, long callTimeoutNanos) {
        // whoever the anchor is by now: a retry asks the one of its own time
        long[] at = due.get(source);
        return at != null && now <= at[0] + callTimeoutNanos ? at[1] : 0;
    }

    /** Whether the link has counted a loss of this source that nothing has yet made up for. */
    public boolean counted(PlayerId player, EventService service) {
        LinkCore core = (LinkCore) get(link, "core");
        return core.sources.unheard(new LinkKey(player, service));
    }

    /** Whether a loss of a player's own source waits for the hub to tell the listeners. */
    public boolean untold(PlayerId player, EventService service) {
        return ((Set<?>) get(get(get(link, "core"), "hub"), "lostPlayers"))
            .contains(new Losses.Source(player, service));
    }

    /** As {@link #untold(PlayerId, EventService)}, for the grouping or the list. */
    public boolean untold(EventService service) {
        Object hub = get(get(link, "core"), "hub");
        return (Boolean) get(hub, service == EventService.ZONE_GROUP_TOPOLOGY ? "lostTopology" : "lostFavourites");
    }

    /** How many events of a player's source the link has applied. */
    public long applied(PlayerId player, EventService service) {
        return ((LinkCore) get(link, "core")).applied.get(new LinkKey(player, service));
    }

    /** Whether an event of this token's subscription has arrived and waits to be applied. */
    public boolean waiting(String token) {
        Object book = get(get(get(link, "eventing"), "subscriptions"), "book");
        Object entry = ((Map<?, ?>) get(book, "byToken")).get(token);
        Object lane = entry == null ? null : get(entry, "lane");
        return lane != null && (!((Deque<?>) get(lane, "queue")).isEmpty()
            || !((Deque<?>) get(lane, "held")).isEmpty());
    }

    /** Has a subscription renewed now, as its timer or the probe would: for a story that must hold that moment. */
    public void renewNow(PlayerId player, EventService service) {
        SubscriptionManager subscriptions = (SubscriptionManager) get(get(link, "eventing"), "subscriptions");
        Object entry = ((Map<?, ?>) get(get(subscriptions, "book"), "entries")).get(new LinkKey(player, service));
        subscriptions.renew(new LinkKey(player, service), (Long) get(entry, "generation"));
    }

    /** For reading a fault by hand only, never judged: what the link holds of a speaker's sources. */
    public boolean live(PlayerId player, EventService service) {
        return ((LinkCore) get(link, "core")).sources.live(new LinkKey(player, service));
    }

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
