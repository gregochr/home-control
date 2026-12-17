package org.gregochr.home.sonos.command;

import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Proxy;
import java.time.Duration;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.command.CommandId;
import org.gregochr.home.platform.core.command.CommandLedger;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.ramp.Curve;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.SonosRig;

/** A ledger that is the rig's real one but for one call, after which a test's action runs on the calling thread. */
final class HookedLedger {

    private HookedLedger() {
    }

    /**
     * The real ledger, except that once the named call has returned {@code then} runs on the calling thread, and, if
     * {@code instead} is not null, the call answers that.
     *
     * @param real the ledger to pass every call to
     * @param call the name of the ledger method to hook
     * @param then what to run after the call, on the calling thread
     * @param instead what the call answers in place of the real answer, or null for the real answer
     * @return the ledger
     */
    static CommandLedger of(CommandLedger real, String call, Runnable then, Object instead) {
        return (CommandLedger) Proxy.newProxyInstance(CommandLedger.class.getClassLoader(),
            new Class<?>[] {CommandLedger.class}, (proxy, method, args) -> {
                Object answer;
                try {
                    answer = method.invoke(real, args);
                } catch (InvocationTargetException e) {
                    throw e.getCause();
                }
                if (method.getName().equals(call)) {
                    then.run();
                    return instead != null ? instead : answer;
                }
                return answer;
            });
    }

    /**
     * A ramp command run for the first room of the rig, with the given ledger in its context.
     *
     * @param rig the rig
     * @param ledger the ledger the run sees
     * @return the run
     */
    static Run runFor(SonosRig rig, CommandLedger ledger) {
        ResourceId resource = rig.room(1);
        ExecutionContext context = ExecutionContext.of(null, null, resource, rig.clock, rig.time.ticker(),
            Duration.ofSeconds(30), ledger);
        return Run.of(new QueuedCommand(new RampSpec(new RampRequest("probe", Curve.LINEAR, 40, 20, 20_000, null,
            false)), new CommandId(UUID.randomUUID()), resource, rig.clock.instant(), SonosRig.CLIENT), context,
            rig.states.catalogue().roomOf(FakeIds.player(1)).orElseThrow());
    }
}
