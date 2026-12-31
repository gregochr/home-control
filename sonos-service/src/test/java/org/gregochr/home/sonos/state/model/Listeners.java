package org.gregochr.home.sonos.state.model;

import java.lang.reflect.Method;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.List;
import java.util.function.BooleanSupplier;
import java.util.function.Consumer;

import org.gregochr.home.sonos.device.Topology;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.DeviceListener;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.PlayerStatus;
import org.gregochr.home.sonos.room.FavouritesCache;
import org.gregochr.home.sonos.upnp.link.LinkTimings;
import org.gregochr.home.sonos.upnp.link.SonosLink;

/** What the model is told of the service's doings, and what it hangs on the service to be told. */
final class Listeners {

    private Listeners() {
    }

    /** Before the service is built: the drops, the retries and the health as the link holds them. */
    static void watch(Run run) {
        Run.Service service = run.service;
        service.seams.observeDrops(() -> dropped(run));
        service.seams.observeRetries(run.loop.clock.ticker(), LinkTimings.production().reconcilePeriod().toNanos());
        run.oracle.note = run.world::log;
        run.loop.taskEnded = run.oracle::answersAreIn;
        run.oracle.anchored = () -> service.seams.anchor().map(Wiring::number).orElse(null);
        run.oracle.named = () -> service.link.transport().topology().map(t -> t.players().stream()
            .map(x -> Wiring.number(x.id())).collect(java.util.stream.Collectors.toSet()))
            .orElse(java.util.Set.of());
        service.seams.observeStatus((id, status) -> tell(run, Wiring.number(id), status));
    }

    static void tell(Run run, int player, PlayerStatus status) {
        run.oracle.status(player, status.reachable().said() ? status.reachable().value() : null,
            status.refuses().said() ? status.refuses().value() : null);
    }

    /** A full queue drops a change: whatever it was of, every source is lost there and then. */
    private static void dropped(Run run) {
        run.world.log("model: a full queue drops a change");
        run.droppedAt = run.loop.nanos();
        for (int p = 1; p <= World.PLAYERS; p++) {
            run.oracle.lose(new Oracle.Key(p, Oracle.Svc.AV), "dropped by a full queue");
            run.oracle.lose(new Oracle.Key(p, Oracle.Svc.RC), "dropped by a full queue");
        }
        run.oracle.lose(run.oracle.source(Oracle.Svc.ZGT, 0), "dropped by a full queue");
        run.oracle.lose(run.oracle.source(Oracle.Svc.CD, 0), "dropped by a full queue");
        run.oracle.topologyDropped = true;
    }

    static FavouritesCache favourites(Run run) {
        return new FavouritesCache(run.loop, run.service.link.transport()::favourites, run.loop.clock.ticker(),
            Duration.ofSeconds(15), () -> reading(run.service));
    }

    /**
     * What takes a read of the favourites, wired as the service wires it: a head that tells the link how the read
     * went has a second argument, an older one has not. Both are the same test against either.
     */
    @SuppressWarnings("unchecked")
    private static Consumer<CallResult<List<Favourite>>> reading(Run.Service service) {
        SonosLink link = service.link;
        Object held = service.states.favourites();
        BooleanSupplier certain = link::favouritesLive;
        for (Method method : held.getClass().getMethods()) {
            if (method.getName().equals("reading") && method.getParameterCount() == 2) {
                Consumer<Boolean> read = answered -> {
                    try {
                        SonosLink.class.getMethod("favouritesRead", boolean.class).invoke(link, answered);
                    } catch (ReflectiveOperationException e) {
                        throw new IllegalStateException(e);
                    }
                };
                try {
                    return (Consumer<CallResult<List<Favourite>>>) method.invoke(held, certain, read);
                } catch (ReflectiveOperationException e) {
                    throw new IllegalStateException(e);
                }
            }
        }
        return service.states.favourites().reading(link::favouritesLive);
    }

    /** The listener that comes after the service's own: what it is told of, a step may fall behind. */
    static void hook(Run run) {
        run.service.link.transport().addListener((DeviceListener) Proxy.newProxyInstance(
            DeviceListener.class.getClassLoader(), new Class<?>[] {DeviceListener.class}, (proxy, method, args) -> {
                if (method.getDeclaringClass() == Object.class) {
                    return switch (method.getName()) {
                        case "equals" -> proxy == args[0];
                        case "hashCode" -> System.identityHashCode(proxy);
                        default -> "hook";
                    };
                }
                if (method.getName().equals("topologyChanged")) {
                    run.oracle.toldPlayers = ((Topology) args[0]).players().stream()
                        .map(player -> Wiring.number(player.id())).collect(java.util.stream.Collectors.toSet());
                    topologyTold(run);
                }
                run.hook("heard " + method.getName());
                return null;
            }));
    }

    private static void topologyTold(Run run) {
        // a queue of a few calls never holds one round of reads: only once it is widened has it caught up.
        // whom the service has forgotten and tracked afresh with this grouping is asked of it first
        for (int p = 1; p <= World.PLAYERS; p++) {
            tell(run, p, run.service.link.transport().status(Wiring.id(p)));
        }
        run.oracle.lastGone();
        run.oracle.namedNow();
        // the grouping told from a read begun after the last drop: the hub's own book has caught up
        if (run.world.listReadSent > run.droppedAt) {
            run.oracle.topologyDropped = false;
        }
    }
}
