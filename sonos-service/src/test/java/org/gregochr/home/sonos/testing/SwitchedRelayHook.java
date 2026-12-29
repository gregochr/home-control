package org.gregochr.home.sonos.testing;

import java.time.Duration;
import java.util.Optional;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.testing.AdvancingWaiter;
import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.platform.core.time.Waiter;
import org.gregochr.home.sonos.relay.RelayStation;
import org.gregochr.home.sonos.command.Mark;
import org.gregochr.home.sonos.command.PlaySpec;
import org.gregochr.home.sonos.command.RelayHook;
import org.gregochr.home.sonos.command.ReloadWindows;
import org.gregochr.home.sonos.command.SonosExecutor;
import org.gregochr.home.sonos.command.SonosRampSettings;
import org.gregochr.home.sonos.device.Favourite;
import org.gregochr.home.sonos.device.FavouritePlay;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;
import org.gregochr.home.sonos.room.RelayKey;

/** The relay of a rig: none, until a test gives it one. */
public final class SwitchedRelayHook implements RelayHook {

    private volatile RelayHook hook = RelayHook.NONE;
    /** The rooms a reload is stopping just now, which the ramp watch of a ramping rig is told of. */
    public final ReloadWindows windows;

    SwitchedRelayHook(RigTime time) {
        this.windows = new ReloadWindows(time.ticker());
    }

    /** Uses this relay from now on. */
    public void use(RelayHook relay) {
        this.hook = relay;
    }

    @Override
    public Optional<Offer> offer(String favouriteId, PlayerId coordinator) {
        return hook.offer(favouriteId, coordinator);
    }

    @Override
    public void played(PlayerId coordinator, PlaySpec spec, FavouritePlay result, Offer offer) {
        hook.played(coordinator, spec, result, offer);
    }

    @Override
    public <T> T send(PlayerId coordinator, RelayKey key, Supplier<T> open, Supplier<T> closed) {
        return hook.send(coordinator, key, open, closed);
    }

    @Override
    public boolean closed() {
        return hook.closed();
    }

    @Override
    public void took(String favouriteId, String alias, Favourite favourite) {
        hook.took(favouriteId, alias, favourite);
    }

    @Override
    public Mark loading(PlayerId coordinator, String target) {
        return hook.loading(coordinator, target);
    }

    @Override
    public void begin(PlayerId coordinator, String target) {
        hook.begin(coordinator, target);
    }

    @Override
    public void stamp(PlayerId coordinator) {
        hook.stamp(coordinator);
    }

    @Override
    public void unstamp(PlayerId coordinator) {
        hook.unstamp(coordinator);
    }

    @Override
    public void ended(PlayerId coordinator, boolean took) {
        hook.ended(coordinator, took);
    }

    @Override
    public void ended(PlayerId coordinator, boolean took, boolean played) {
        hook.ended(coordinator, took, played);
    }

    @Override
    public void found(PlayerId coordinator, TransportState state, String uri) {
        hook.found(coordinator, state, uri);
    }

    @Override
    public boolean seenSince(PlayerId coordinator, Mark since) {
        return hook.seenSince(coordinator, since);
    }

    /** The executor of a rig, which asks this relay. */
    static SonosExecutor executor(RigWiring wiring, SonosRig rig, ManualClock clock, Duration relativeLockWait,
                                  int maxRamps) {
        SonosRampSettings ramp = maxRamps > 0
            ? new SonosRampSettings(maxRamps, SonosRampSettings.DEFAULT.markLifeNanos(),
                SonosRampSettings.DEFAULT.stops()) : SonosRampSettings.DEFAULT;
        return new SonosExecutor(rig.sonos, rig.states, rig.locks, wiring.refresh(), wakingWaiter(clock),
            new SonosExecutor.Timing(relativeLockWait, Duration.ofSeconds(2)), ramp, rig.relayHook,
            rig.counts);
    }

    /**
     * A waiter that advances manual time, and now and then wakes early without any time passing, as a real condition
     * can, so a wait has to check the clock again. It is deterministic: every third wait wakes early, every third
     * advances time and still reports a wake-up, the rest advance time and report the deadline.
     */
    private static Waiter wakingWaiter(ManualClock clock) {
        Waiter advancing = new AdvancingWaiter(clock);
        AtomicInteger waits = new AtomicInteger();
        return (condition, deadline) -> switch (waits.getAndIncrement() % 3) {
            case 0 -> true;
            case 1 -> advancing.awaitUntil(condition, deadline) || true;
            default -> advancing.awaitUntil(condition, deadline);
        };
    }

    @Override
    public void checking(PlayerId coordinator, RelayKey key, RelayStation station, long since) {
        hook.checking(coordinator, key, station, since);
    }

    @Override
    public Undelivered arm(PlayerId coordinator, RelayKey key, boolean collected) {
        return hook.arm(coordinator, key, collected);
    }

    @Override
    public boolean silent(PlayerId coordinator) {
        return hook.silent(coordinator);
    }

    @Override
    public void checked(PlayerId coordinator) {
        hook.checked(coordinator);
    }

    @Override
    public void unchecked(PlayerId coordinator) {
        hook.unchecked(coordinator);
    }
}
