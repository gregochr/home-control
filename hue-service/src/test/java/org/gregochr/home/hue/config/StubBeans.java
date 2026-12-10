package org.gregochr.home.hue.config;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.util.List;
import java.util.Map;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.concurrent.Semaphore;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import org.gregochr.home.hue.bridge.BridgeKit;
import org.gregochr.home.hue.command.HueSpec;
import org.gregochr.home.platform.core.command.CommandExecutor;
import org.gregochr.home.platform.core.command.ExecutionContext;
import org.gregochr.home.platform.core.command.Outcome;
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

    private static final AtomicBoolean FAIL_NEXT = new AtomicBoolean();

    /**
     * Makes the next command the stub runs fail with {@code device-offline}, as a bridge that stops answering while
     * the command is running does (a bridge already known to be offline refuses the command at once, before it is
     * queued, so no command event would follow).
     */
    public static void failNextRunWithDeviceOffline() {
        FAIL_NEXT.set(true);
    }

    /** Forgets the commands run so far and any failure still asked for. */
    public static void reset() {
        RUN.clear();
        FAIL_NEXT.set(false);
    }

    /**
     * Waits, on the executor's own signal, until the stub executor has run the command.
     *
     * @param spec the command
     * @throws InterruptedException if interrupted
     */
    public static void awaitRun(HueSpec spec) throws InterruptedException {
        while (!RUN.contains(spec)) {
            if (!RAN.tryAcquire(BridgeKit.patience().toMillis(), TimeUnit.MILLISECONDS)) {
                throw new AssertionError("The stub executor did not run " + spec);
            }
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
            RUN.add((HueSpec) command.spec());
            RAN.release();
            if (FAIL_NEXT.compareAndSet(true, false)) {
                return new Outcome.Failed(new Problem(ProblemType.DEVICE_OFFLINE, "Device offline",
                    "The bridge did not answer", Map.of()));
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
