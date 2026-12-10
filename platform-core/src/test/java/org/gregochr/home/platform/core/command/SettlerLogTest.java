package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.List;
import java.util.Map;

import ch.qos.logback.classic.Level;
import ch.qos.logback.classic.Logger;
import ch.qos.logback.classic.spi.ILoggingEvent;
import ch.qos.logback.core.read.ListAppender;
import org.gregochr.home.platform.core.problem.Problem;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.slf4j.LoggerFactory;

/**
 * A command that fails is logged once at INFO when it becomes final (H6a, D15): its name, its resource, the problem
 * type and the client, and never a value or the problem's detail. Success, supersession and a drop as stale are not
 * failures and log nothing.
 */
class SettlerLogTest {

    private static final String SECRET = "volume-47-secret-detail";

    private final QueueHarness h = new QueueHarness("lounge");
    private final ListAppender<ILoggingEvent> logs = new ListAppender<>();
    private final Logger logger = (Logger) LoggerFactory.getLogger(Settler.class);

    @BeforeEach
    void capture() {
        logs.start();
        logger.addAppender(logs);
    }

    @AfterEach
    void release() {
        logger.detachAppender(logs);
        logs.stop();
    }

    private static FakeCommandSpec brightness() {
        return FakeCommandSpec.named("brightness").family("brightness").desired(before -> 47).build();
    }

    private List<ILoggingEvent> lines() {
        return List.copyOf(logs.list);
    }

    @Test
    void aFailedCommandIsLoggedOnceAtInfoWithItsKindResourceProblemTypeAndClient() {
        h.behaviour = (command, context) -> new Outcome.Failed(
            new Problem(ProblemType.DEVICE_OFFLINE, "Offline", SECRET, Map.of("volume", SECRET)));
        h.enqueue("lounge", brightness());

        h.runNext("lounge");

        assertThat(lines()).hasSize(1);
        ILoggingEvent line = lines().get(0);
        assertThat(line.getLevel()).isEqualTo(Level.INFO);
        assertThat(line.getFormattedMessage()).isEqualTo(
            "Command brightness on rooms/lounge failed with urn:home-control:problem:device-offline "
                + "(client test-client)");
    }

    @Test
    void theLineNeverCarriesTheProblemDetailOrAValue() {
        h.behaviour = (command, context) -> new Outcome.Failed(
            new Problem(ProblemType.DEVICE_ERROR, "Device error", SECRET, Map.of("volume", SECRET)));
        h.enqueue("lounge", brightness());

        h.runNext("lounge");

        assertThat(lines()).isNotEmpty().allSatisfy(line -> {
            assertThat(line.getFormattedMessage()).doesNotContain(SECRET).doesNotContain("47")
                .doesNotContain("Device error");
            assertThat(line.getArgumentArray()).doesNotContain(SECRET);
        });
    }

    @Test
    void anExecutorThatThrowsIsAFailureAndIsLoggedAsOne() {
        h.behaviour = (command, context) -> {
            throw new IllegalStateException(SECRET);
        };
        h.enqueue("lounge", brightness());

        h.runNext("lounge");

        assertThat(lines()).hasSize(1);
        assertThat(lines().get(0).getFormattedMessage()).contains("failed with urn:home-control:problem:internal")
            .doesNotContain(SECRET);
    }

    @Test
    void aSuccessLogsNothing() {
        h.enqueue("lounge", brightness());

        h.runNext("lounge");

        assertThat(lines()).isEmpty();
    }

    @Test
    void aDroppedStaleCommandIsNotAFailure() {
        h.behaviour = (command, context) -> new Outcome.DroppedStale();
        h.enqueue("lounge", brightness());

        h.runNext("lounge");

        assertThat(lines()).isEmpty();
    }

    @Test
    void aSupersededCommandIsNormalFlowAndLogsNothing() {
        h.enqueue("lounge", FakeCommandSpec.named("first").family("brightness").desired(before -> 10).build());
        h.enqueue("lounge", FakeCommandSpec.named("second").family("brightness").desired(before -> 20).build());

        h.runNext("lounge");

        assertThat(lines()).isEmpty();
    }

    @Test
    void aMergedCommandIsNormalFlowAndLogsNothing() {
        FakeCommandSpec second = FakeCommandSpec.named("second").family("brightness").combine(earlier ->
            java.util.Optional.of(new Combination.Merged(FakeCommandSpec.named("merged").family("brightness")
                .build()))).build();
        CommandId first = h.enqueue("lounge", brightness());
        h.enqueue("lounge", second);

        assertThat(h.queues.status(first).orElseThrow().outcome()).isInstanceOf(Outcome.Merged.class);
        h.runNext("lounge");

        assertThat(lines()).isEmpty();
    }

    @Test
    void aCommandSettledTwiceIsLoggedOnce() {
        QueuedCommand command = new QueuedCommand(brightness(), new CommandId(new java.util.UUID(0, 99)),
            QueueHarness.room("lounge"), h.clock.instant(), "test-client");
        Settler settler = new Settler(h.deps, h.queues.outcomes(), QueueHarness.room("lounge"));
        Outcome failed = new Outcome.Failed(new Problem(ProblemType.DEVICE_ERROR, "Device error", null, null));

        settler.settle(command, failed, null);
        settler.settle(command, failed, null);

        assertThat(lines()).hasSize(1);
    }
}
