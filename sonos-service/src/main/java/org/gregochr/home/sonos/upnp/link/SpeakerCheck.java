package org.gregochr.home.sonos.upnp.link;

import java.util.List;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.Executor;
import java.util.function.BiFunction;
import java.util.function.Consumer;
import java.util.function.Function;
import java.util.function.Supplier;

import org.gregochr.home.platform.core.time.Deadline;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.TransportState;

/**
 * One check of a player (ADR-0043): its transport state, volume and mute, in parallel, each with its own deadline. An
 * answer counts as soon as it arrives. A timeout is not noted call by call: the check is silent if a call timed out and
 * none was answered, which is told to health once. Everything a check finds carries the mark of its claim. A
 * coordinator's transport state, or a volume or mute, that differs from what the listeners were last told requests a
 * full read of that service. It asks for no topology read of its own unless it marks the player offline.  <p>It blocks
 * until all three calls have ended, so it runs on an executor that does not queue them behind it.
 */
final class SpeakerCheck implements BiFunction<PlayerId, PlayerHealth.Mark, SpeakerCheck.Found> {

    /** What a check found that its caller needs: whether a call could not reach the player. */
    record Found(boolean unreachable) {
    }

    private final LinkedTransport transport;
    private final TopologyCache cache;
    private final PlayerHealth health;
    private final LastTold told;
    private final Consumer<LinkKey> request;
    private final Executor executor;
    private final Supplier<Deadline> deadline;

    SpeakerCheck(LinkedTransport transport, TopologyCache cache, PlayerHealth health, LastTold told,
                Consumer<LinkKey> request, Executor executor, Supplier<Deadline> deadline) {
        this.transport = transport;
        this.cache = cache;
        this.health = health;
        this.told = told;
        this.request = request;
        this.executor = executor;
        this.deadline = deadline;
    }

    @Override
    public Found apply(PlayerId player, PlayerHealth.Mark mark) {
        CompletableFuture<CallResult<TransportState>> state = ask(player, mark,
            limit -> transport.calls.transportInfo(player, limit));
        CompletableFuture<CallResult<Integer>> volume = ask(player, mark,
            limit -> transport.calls.volume(player, limit));
        CompletableFuture<CallResult<Boolean>> mute = ask(player, mark,
            limit -> transport.calls.mute(player, limit));
        List<CallResult<?>> results = List.of(state.join(), volume.join(), mute.join());
        compare(player, value(state.join()), value(volume.join()), value(mute.join()));
        boolean timedOut = results.stream().anyMatch(CallResult.TimedOut.class::isInstance);
        // Every answer was noted as it arrived, so a check with one is not silence. One without one that still finds an
        // answer noted since its claim is out of date, and health asks for another.
        boolean answered = results.stream()
            .anyMatch(result -> !(result instanceof CallResult.TimedOut || result instanceof CallResult.Unreachable));
        if (timedOut && !answered && health.silent(player, mark)) {
            transport.readTopologyAgain();
        }
        return new Found(results.stream().anyMatch(CallResult.Unreachable.class::isInstance));
    }

    /** One call of a check, on the executor, its answer noted as soon as it arrives. */
    private <T> CompletableFuture<CallResult<T>> ask(PlayerId player, PlayerHealth.Mark mark,
                                                     Function<Deadline, CallResult<T>> call) {
        return CompletableFuture.supplyAsync(() -> {
            CallResult<T> result = call.apply(deadline.get());
            if (!(result instanceof CallResult.TimedOut)) {
                health.record(player, mark, result);
            }
            return result;
        }, executor);
    }

    /** Requests a full read of each service whose answer differs from what the listeners were last told. */
    private void compare(PlayerId player, TransportState state, Integer volume, Boolean muted) {
        boolean coordinator = cache.current().stream().flatMap(topology -> topology.groups().stream())
            .anyMatch(group -> player.equals(group.coordinator()));
        if (coordinator && state != null && state != told.transport(player)) {
            request.accept(new LinkKey(player, EventService.AV_TRANSPORT));
        }
        if (differs(volume, told.volume(player)) || differs(muted, told.muted(player))) {
            request.accept(new LinkKey(player, EventService.RENDERING_CONTROL));
        }
    }

    private static <T> T value(CallResult<T> result) {
        return result instanceof CallResult.Ok<T> ok ? ok.value() : null;
    }

    private static boolean differs(Object probed, Object last) {
        return probed != null && !probed.equals(last);
    }
}
