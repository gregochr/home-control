package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;
import static org.gregochr.home.platform.core.command.QueueHarness.room;

import java.time.Duration;
import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.problem.CommandRejectedException;
import org.gregochr.home.platform.core.problem.ProblemType;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** The callback an enqueue may be given: told once, when a command is accepted and before it can run. */
class AcceptedCallbackTest {

    private static final String LOUNGE = "lounge";

    private final QueueHarness h = new QueueHarness(LOUNGE);
    private final List<String> told = new ArrayList<>();

    private CommandId enqueue(CommandSpec spec, String name) {
        return h.queues.enqueue(room(LOUNGE), spec, "test", () -> told.add(name));
    }

    private static FakeCommandSpec plain() {
        return FakeCommandSpec.named("plain").build();
    }

    private void assertRejected(ProblemType type) {
        FakeCommandSpec spec = plain();
        assertThatThrownBy(() -> enqueue(spec, "rejected")).isInstanceOfSatisfying(
            CommandRejectedException.class, refused -> assertThat(refused.problem().type()).isEqualTo(type));
    }

    @Test
    void itIsToldOnceForEachCommandInOrderAndBeforeTheCommandIsInTheQueue() {
        List<String> pending = new ArrayList<>();

        h.queues.enqueue(room(LOUNGE), plain(), "test", () -> pending.add(h.state(LOUNGE).pendingCommandId()));
        CommandId first = enqueue(plain(), "second");
        enqueue(plain(), "third");

        assertThat(pending).containsExactly((String) null);
        assertThat(told).containsExactly("second", "third");
        assertThat(h.state(LOUNGE).pendingCommandId()).isNotEqualTo(first.toString()).isNotNull();
        assertThat(h.seen).isEmpty();
    }

    @Test
    void aFullQueueIsNotTold() {
        for (int i = 0; i < QueuePlanner.MAX_QUEUED; i++) {
            h.enqueue(LOUNGE, plain());
        }

        assertRejected(ProblemType.QUEUE_FULL);

        assertThat(told).isEmpty();
    }

    @Test
    void anOfflineDeviceAndAShutdownAreNotTold() {
        h.offline.add(room(LOUNGE));
        assertRejected(ProblemType.DEVICE_OFFLINE);
        h.offline.clear();
        h.queues.shutdown(Duration.ZERO);

        assertRejected(ProblemType.SHUTTING_DOWN);
        assertThat(told).isEmpty();
    }

    @Test
    void aCallbackThatThrowsLeavesTheQueueAsItWas() {
        CommandId on = h.enqueue(LOUNGE, TestSpecs.on());

        ResourceId lounge = room(LOUNGE);
        CommandSpec off = TestSpecs.off();
        Runnable failing = () -> {
            throw new IllegalStateException("not told");
        };
        assertThatThrownBy(() -> h.queues.enqueue(lounge, off, "test", failing)).hasMessage("not told");

        assertThat(h.state(LOUNGE).pendingCommandId()).isEqualTo(on.toString());
        assertThat(h.queues.status(on).orElseThrow().outcome()).isNull();
        assertThat(h.runNext(LOUNGE)).isTrue();
        assertThat(h.runNext(LOUNGE)).isFalse();
        assertThat(h.seen).extracting(QueueHarness.Seen::command).containsExactly("on");
    }

    @Test
    void aRePostOfARampIsNotToldOnEitherPath() {
        RampRig rig = new RampRig(LOUNGE);
        RampSpec spec = rig.spec("key", RampRig.plan(RampRig.GLIDING, 40, 20, 5_000));
        List<String> posts = new ArrayList<>();
        CommandId first = rig.h.queues.enqueue(room(LOUNGE), spec, "test", () -> posts.add("first"));

        CommandId again = rig.h.queues.enqueue(room(LOUNGE), spec, "test", () -> posts.add("again"));
        // The path a re-post takes when its ramp arrived after it was first looked for.
        CommandId raced = rig.h.queues.queueFor(room(LOUNGE)).orElseThrow().enqueue(new QueuedCommand(spec,
            new CommandId(rig.h.deps.ids().get()), room(LOUNGE), rig.h.clock.instant(), "test"),
            numbered -> posts.add("raced"));

        assertThat(again).isEqualTo(first);
        assertThat(raced).isEqualTo(first);
        assertThat(posts).containsExactly("first");
    }
}
