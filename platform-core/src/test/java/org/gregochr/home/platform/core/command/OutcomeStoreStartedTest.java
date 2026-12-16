package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicReference;

import org.gregochr.home.platform.core.testing.Bounded;
import org.gregochr.home.platform.core.testing.ManualScheduler;
import org.junit.jupiter.api.Test;

/** What a {@code Prefer: wait} on a ramp reports when its deadline fires after the ramp has been installed. */
class OutcomeStoreStartedTest {

    private static final CommandId ID = new CommandId(new UUID(3, 3));

    @Test
    void aDeadlineThatFiresAfterTheInstallAnswersStartedNotTimedOut() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicBoolean installed = new AtomicBoolean();
        CommandStatus running = new CommandStatus(ID, "ramp", CommandStatus.Phase.RUNNING, null);
        OutcomeStore store = new OutcomeStore(System::nanoTime, scheduler, id -> Optional.of(running),
            id -> installed.get());
        var waiter = store.awaitStarted(ID, Duration.ofSeconds(1));
        assertThat(waiter).isNotDone();

        installed.set(true);
        scheduler.advance(Duration.ofSeconds(2));

        OutcomeStore.Started answer = Bounded.result(waiter);
        assertThat(answer.installed()).isTrue();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
    }

    @Test
    void aDeadlineThatFiresBeforeTheInstallAnswersNotStarted() {
        ManualScheduler scheduler = new ManualScheduler();
        CommandStatus queued = new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null);
        OutcomeStore store = new OutcomeStore(System::nanoTime, scheduler, id -> Optional.of(queued), id -> false);
        var waiter = store.awaitStarted(ID, Duration.ofSeconds(1));

        scheduler.advance(Duration.ofSeconds(2));

        assertThat(Bounded.result(waiter).installed()).isFalse();
    }

    @Test
    void aRampInstalledBetweenTheStatusReadAndTheInstalledCheckIsNotReportedQueued() {
        AtomicReference<CommandStatus> status = new AtomicReference<>(
            new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null));
        CommandStatus running = new CommandStatus(ID, "ramp", CommandStatus.Phase.RUNNING, null);
        OutcomeStore store = new OutcomeStore(System::nanoTime, new ManualScheduler(),
            id -> Optional.of(status.get()), id -> {
                status.set(running);
                return true;
            });

        OutcomeStore.Started answer = Bounded.result(store.awaitStarted(ID, Duration.ofSeconds(1)));

        assertThat(answer.installed()).isTrue();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
    }

    @Test
    void aDeadlineThatFindsTheRampInstalledAfterReadingItQueuedAnswersRunning() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicBoolean armed = new AtomicBoolean();
        AtomicReference<CommandStatus> status = new AtomicReference<>(
            new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null));
        CommandStatus running = new CommandStatus(ID, "ramp", CommandStatus.Phase.RUNNING, null);
        OutcomeStore store = new OutcomeStore(System::nanoTime, scheduler, id -> Optional.of(status.get()), id -> {
            if (!armed.get()) {
                return false;
            }
            status.set(running);
            return true;
        });
        var waiter = store.awaitStarted(ID, Duration.ofSeconds(1));
        armed.set(true);

        scheduler.advance(Duration.ofSeconds(2));

        OutcomeStore.Started answer = Bounded.result(waiter);
        assertThat(answer.installed()).isTrue();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.RUNNING);
    }

    @Test
    void aRampThatHasAlreadyEndedWhenTheInstallIsConfirmedAnswersItsFinalStatus() {
        AtomicReference<CommandStatus> status = new AtomicReference<>(
            new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null));
        CommandStatus done = new CommandStatus(ID, "ramp", CommandStatus.Phase.FINAL,
            new Outcome.Succeeded(false, null));
        OutcomeStore store = new OutcomeStore(System::nanoTime, new ManualScheduler(),
            id -> Optional.of(status.get()), id -> {
                status.set(done);
                return true;
            });

        OutcomeStore.Started answer = Bounded.result(store.awaitStarted(ID, Duration.ofSeconds(1)));

        assertThat(answer.installed()).isFalse();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.FINAL);
    }

    @Test
    void aDeadlineThatFindsTheRampEndedAfterItWasInstalledAnswersItsFinalStatus() {
        ManualScheduler scheduler = new ManualScheduler();
        AtomicBoolean armed = new AtomicBoolean();
        AtomicReference<CommandStatus> status = new AtomicReference<>(
            new CommandStatus(ID, "ramp", CommandStatus.Phase.QUEUED, null));
        CommandStatus done = new CommandStatus(ID, "ramp", CommandStatus.Phase.FINAL,
            new Outcome.Succeeded(false, null));
        OutcomeStore store = new OutcomeStore(System::nanoTime, scheduler, id -> Optional.of(status.get()), id -> {
            if (!armed.get()) {
                return false;
            }
            status.set(done);
            return true;
        });
        var waiter = store.awaitStarted(ID, Duration.ofSeconds(1));
        armed.set(true);

        scheduler.advance(Duration.ofSeconds(2));

        OutcomeStore.Started answer = Bounded.result(waiter);
        assertThat(answer.installed()).isFalse();
        assertThat(answer.status().phase()).isEqualTo(CommandStatus.Phase.FINAL);
    }
}
