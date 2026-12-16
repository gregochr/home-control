package org.gregochr.home.hue.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.command.HueSpec;
import org.gregochr.home.hue.command.RampSpec;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
import org.gregochr.home.platform.core.command.RampPoint;
import org.gregochr.home.platform.core.command.QueuedCommand;
import org.gregochr.home.platform.core.liveness.Halter;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.context.annotation.Primary;

/**
 * What the Spring tests of the service replace: an executor that records every command and succeeds at once, and a
 * halter that records instead of halting the test JVM.
 */
@TestConfiguration(proxyBeanMethods = false)
@Import(StubBeans.Halting.class)
public class StubBeans {

    /** The application key that the key file of every Spring test holds. */
    public static final String APP_KEY = "test-app-key-0000";

    /** Every command the stub executor ran, in order. */
    public static final List<HueSpec> RUN = new CopyOnWriteArrayList<>();

    private static final Semaphore RAN = new Semaphore(0);

    private static final AtomicReference<Problem> FAIL_NEXT = new AtomicReference<>();

    private static final AtomicBoolean STALE_NEXT = new AtomicBoolean();

    private static final AtomicReference<Gate> HOLD_NEXT = new AtomicReference<>();

    /** A hold on the stub executor's next command: it does not finish until a test releases it. */
    public static final class Gate {

        private final CountDownLatch entered = new CountDownLatch(1);
        private final CountDownLatch released = new CountDownLatch(1);

        /**
         * Waits until the stub executor has taken the held command and is waiting at the gate, so that anything sent
         * after this returns queues behind it.
         *
         * @throws InterruptedException if interrupted
         */
        public void awaitEntered() throws InterruptedException {
            if (!entered.await(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssertionError("The stub executor did not reach the hold");
            }
        }

        /** Lets the held command finish, and every later one through. */
        public void release() {
            released.countDown();
        }

        private void await() throws InterruptedException {
            entered.countDown();
            released.await(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS);
        }
    }

    /**
     * Holds the next command the stub runs, after it has been recorded, until the gate is released, so that the
     * resource's pending state (its desired state and pending command) stays as it is while a test reads it.
     *
     * @return the gate
     */
    public static Gate holdNextRun() {
        Gate gate = new Gate();
        HOLD_NEXT.set(gate);
        return gate;
    }

    /** Makes the next command the stub runs end {@code dropped_stale}, as one that a newer command overtook does. */
    public static void dropNextRunAsStale() {
        STALE_NEXT.set(true);
    }

    /**
     * Makes the next command the stub runs fail with {@code device-offline}, as a bridge that stops answering while
     * the command is running does (a bridge already known to be offline refuses the command at once, before it is
     * queued, so no command event would follow).
     */
    public static void failNextRunWithDeviceOffline() {
        failNextRunWith(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline", "The bridge did not answer",
            Map.of()));
    }

    /**
     * Makes the next command the stub runs fail as a restore with no snapshot does: {@code conflict} with
     * {@code reason: no-snapshot}.
     */
    public static void failNextRunWithNoSnapshot() {
        failNextRunWith(new Problem(ProblemType.CONFLICT, "Conflict", "The group has no snapshot to restore",
            Map.of("reason", "no-snapshot")));
    }

    private static void failNextRunWith(Problem problem) {
        FAIL_NEXT.set(problem);
    }

    /** Forgets the commands run so far and any failure still asked for. */
    public static void reset() {
        RUN.clear();
        FAIL_NEXT.set(null);
        STALE_NEXT.set(false);
        Gate held = HOLD_NEXT.getAndSet(null);
        if (held != null) {
            held.release();
        }
    }

    /**
     * Waits, on the executor's own signal, until the stub executor has run the command.
     *
     * @param spec the command
     * @throws InterruptedException if interrupted
     */
    public static void awaitRun(HueSpec spec) throws InterruptedException {
        while (!RUN.contains(spec)) {
            awaitAnotherRun();
        }
    }

    /**
     * Waits, on the executor's own signal, for the stub executor to run one more command than it had.
     *
     * @throws InterruptedException if interrupted
     */
    public static void awaitAnotherRun() throws InterruptedException {
        if (!RAN.tryAcquire(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS)) {
            throw new AssertionError("The stub executor ran no more commands");
        }
    }

    /** Every status the watchdog asked the halter to halt with. */
    public static final List<Integer> HALTS = new CopyOnWriteArrayList<>();

    /**
     * Writes a key file holding {@link #APP_KEY}, for {@code hue.app-key-file}. It is deleted when the JVM ends.
     *
     * @return the file
     */
    public static Path keyFile() {
        try {
            Path file = Files.createTempFile("hue-app-key", ".txt");
            Files.writeString(file, APP_KEY + "\n", StandardCharsets.UTF_8);
            file.toFile().deleteOnExit();
            return file;
        } catch (IOException e) {
            throw new UncheckedIOException(e);
        }
    }

    @Bean
    @Primary
    CommandExecutor stubExecutor() {
        return (QueuedCommand command, ExecutionContext context) -> {
            if (command.spec() instanceof RampPoint) {
                return StubRamps.pointApplied(context);
            }
            if (command.spec() instanceof RampSpec ramp) {
                RUN.add(ramp);
                RAN.release();
                return new Outcome.Ongoing(StubRamps.started(ramp.request(), context));
            }
            RUN.add((HueSpec) command.spec());
            RAN.release();
            Gate hold = HOLD_NEXT.getAndSet(null);
            if (hold != null) {
                try {
                    hold.await();
                } catch (InterruptedException e) {
                    Thread.currentThread().interrupt();
                }
            }
            if (STALE_NEXT.compareAndSet(true, false)) {
                return new Outcome.DroppedStale();
            }
            Problem failure = FAIL_NEXT.getAndSet(null);
            if (failure != null) {
                return new Outcome.Failed(failure);
            }
            return new Outcome.Succeeded(false, null);
        };
    }

    /** A halter that records instead of halting the test JVM. */
    @TestConfiguration(proxyBeanMethods = false)
    public static class Halting {

        @Bean
        Halter recordingHalter() {
            return HALTS::add;
        }
    }
}
