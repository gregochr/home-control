package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Optional;
import java.util.UUID;

import org.gregochr.home.platform.core.ResourceId;
import org.gregochr.home.platform.core.ResourceKey;
import org.gregochr.home.platform.core.ResourceKind;
import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

class QueuePlannerTest {

    private static final ResourceId LOUNGE = new ResourceId(ResourceKey.of("hue"), ResourceKind.of("rooms"),
        ResourceKey.of("lounge"));
    private static final Instant T0 = Instant.parse("2026-12-05T10:00:00Z");

    private static CommandId id(long n) {
        return new CommandId(new UUID(0, n));
    }

    private static QueuedCommand queued(CommandSpec spec, long n) {
        return queued(spec, n, T0);
    }

    private static QueuedCommand queued(CommandSpec spec, long n, Instant at) {
        return new QueuedCommand(spec, id(n), LOUNGE, at, "client-" + n);
    }

    private static PlanResult.Plan plan(List<QueuedCommand> queue, QueuedCommand incoming) {
        PlanResult result = QueuePlanner.plan(queue, incoming);
        assertThat(result).isInstanceOf(PlanResult.Plan.class);
        return (PlanResult.Plan) result;
    }

    private static List<String> names(PlanResult.Plan plan) {
        return plan.queue().stream().map(command -> command.spec().name()).toList();
    }

    private static List<Outcome> outcomesOf(PlanResult.Plan plan) {
        return plan.settled().stream().map(Settled::outcome).toList();
    }

    @Test
    void anEmptyQueueSimplyAppendsTheCommand() {
        QueuedCommand on = queued(TestSpecs.on(), 1);
        PlanResult.Plan plan = plan(List.of(), on);
        assertThat(plan.queue()).containsExactly(on);
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void theInputListIsNeverChanged() {
        List<QueuedCommand> queue = new ArrayList<>(List.of(queued(TestSpecs.setVolume(10), 1)));
        plan(queue, queued(TestSpecs.setVolume(20), 2));
        assertThat(queue).hasSize(1);
        assertThat(queue.getFirst().id()).isEqualTo(id(1));
    }

    // Supersession: one test per row of PLAN 3.3

    @Test
    void setVolumeSupersedesAnEarlierSetVolume() {
        QueuedCommand first = queued(TestSpecs.setVolume(10), 1);
        QueuedCommand second = queued(TestSpecs.setVolume(20), 2);
        PlanResult.Plan plan = plan(List.of(first), second);
        assertThat(plan.queue()).containsExactly(second);
        assertThat(plan.settled()).containsExactly(new Settled(first, new Outcome.Superseded(id(2))));
    }

    @Test
    void groupFavouriteUngroupAllRun() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.group(), 1), queued(TestSpecs.favourite(), 2)),
            queued(TestSpecs.ungroup(), 3));
        assertThat(names(plan)).containsExactly("group", "favourite", "ungroup");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void groupThenUngroupSupersedesTheGroup() {
        QueuedCommand group = queued(TestSpecs.group(), 1);
        PlanResult.Plan plan = plan(List.of(group), queued(TestSpecs.ungroup(), 2));
        assertThat(names(plan)).containsExactly("ungroup");
        assertThat(plan.settled()).containsExactly(new Settled(group, new Outcome.Superseded(id(2))));
    }

    @Test
    void aGroupToggleNeverSupersedesTheGroupItReads() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.group(), 1)), queued(TestSpecs.groupToggle(), 2));
        assertThat(names(plan)).containsExactly("group", "group-toggle");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void anOffSupersedesAQueuedToggleBecauseOffDoesNotReadTheState() {
        QueuedCommand toggle = queued(TestSpecs.toggle(), 1);
        PlanResult.Plan plan = plan(List.of(toggle), queued(TestSpecs.off(), 2));
        assertThat(names(plan)).containsExactly("off");
        assertThat(outcomesOf(plan)).containsExactly(new Outcome.Superseded(id(2)));
    }

    @Test
    void anUngroupSupersedesAQueuedGroupToggle() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.groupToggle(), 1)), queued(TestSpecs.ungroup(), 2));
        assertThat(names(plan)).containsExactly("ungroup");
    }

    @Test
    void groupGroupToggleUngroupLeavesOnlyTheUngroup() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.group(), 1), queued(TestSpecs.groupToggle(), 2)),
            queued(TestSpecs.ungroup(), 3));
        assertThat(names(plan)).containsExactly("ungroup");
        assertThat(plan.settled()).extracting(Settled::command).extracting(QueuedCommand::id)
            .containsExactly(id(2), id(1));
        assertThat(outcomesOf(plan)).containsOnly(new Outcome.Superseded(id(3)));
    }

    @Test
    void aToggleThenAnOnBothRun() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.toggle(), 1)), queued(TestSpecs.on(), 2));
        assertThat(names(plan)).containsExactly("toggle", "on");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void offCoversLightAndSceneRecall() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.light("on"), 1), queued(TestSpecs.recall(), 2)),
            queued(TestSpecs.off(), 3));
        assertThat(names(plan)).containsExactly("off");
        assertThat(plan.settled()).hasSize(2);
    }

    @Test
    void aPartialLightNeverCoversASceneRecall() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.recall(), 1)), queued(TestSpecs.light("brightness"), 2));
        assertThat(names(plan)).containsExactly("recall", "light");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void aSceneRecallCoversOnLightAndEarlierRecalls() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.on(), 1), queued(TestSpecs.light("mirek"), 2)),
            queued(TestSpecs.recall(), 3));
        assertThat(names(plan)).containsExactly("recall");
        PlanResult.Plan again = plan(plan.queue(), queued(TestSpecs.recall(), 4));
        assertThat(names(again)).containsExactly("recall");
        assertThat(again.queue().getFirst().id()).isEqualTo(id(4));
    }

    @Test
    void anOnCoversOnAndOffButNotALightUpdate() {
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.light("brightness"), 1)), queued(TestSpecs.on(), 2));
        assertThat(names(plan)).containsExactly("light", "on");
    }

    @Test
    void aPartialLightCoversAnEarlierLightWhoseFieldsItIncludes() {
        QueuedCommand narrow = queued(TestSpecs.light("a"), 1);
        PlanResult.Plan plan = plan(List.of(narrow, queued(TestSpecs.independent("y"), 2)),
            queued(TestSpecs.light("a", "b"), 3));
        assertThat(names(plan)).containsExactly("y", "light");
        assertThat(plan.settled()).containsExactly(new Settled(narrow, new Outcome.Superseded(id(3))));
    }

    @Test
    void aPartialLightDoesNotCoverAnEarlierLightWithOtherFields() {
        QueuedCommand wide = queued(TestSpecs.light("a", "b"), 1);
        PlanResult.Plan plan = plan(List.of(wide, queued(TestSpecs.independent("y"), 2)),
            queued(TestSpecs.light("a"), 3));
        assertThat(names(plan)).containsExactly("light", "y", "light");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void aMergedLightCoversMoreThanEitherPart() {
        QueuedCommand wide = queued(TestSpecs.light("brightness", "mirek"), 1);
        QueuedCommand other = queued(TestSpecs.independent("x"), 2);
        QueuedCommand mirek = queued(TestSpecs.light("mirek"), 3, T0.plusSeconds(1));
        QueuedCommand brightness = queued(TestSpecs.light("brightness"), 4, T0.plusSeconds(2));
        assertThat(brightness.spec().covers(wide.spec())).isFalse();
        assertThat(mirek.spec().covers(wide.spec())).isFalse();

        PlanResult.Plan plan = plan(List.of(wide, other, mirek), brightness);

        assertThat(names(plan)).containsExactly("x", "light");
        QueuedCommand survivor = plan.queue().getLast();
        assertThat(TestSpecs.fieldsOf(survivor.spec())).containsExactlyInAnyOrder("brightness", "mirek");
        assertThat(plan.settled()).containsExactlyInAnyOrder(
            new Settled(mirek, new Outcome.Merged(id(4))),
            new Settled(wide, new Outcome.Superseded(id(4))));
    }

    @Test
    void theWalkContinuesPastACommandOfTheFamilyThatIsNotCoveredAndDoesNotDependOnIt() {
        QueuedCommand light = queued(TestSpecs.light("on"), 1);
        QueuedCommand recall = queued(TestSpecs.recall(), 2);
        PlanResult.Plan plan = plan(List.of(light, recall), queued(TestSpecs.light("on"), 3));
        assertThat(names(plan)).containsExactly("recall", "light");
        assertThat(plan.settled()).containsExactly(new Settled(light, new Outcome.Superseded(id(3))));
    }

    @Test
    void theWalkStopsAtADependentCommandThatIsNotSuperseded() {
        QueuedCommand volume = queued(TestSpecs.setVolume(10), 1);
        QueuedCommand step = queued(TestSpecs.volumeUp(1), 2);
        PlanResult.Plan plan = plan(List.of(volume, step), queued(TestSpecs.setVolume(30), 3));
        assertThat(names(plan)).containsExactly("set-volume", "volume-up", "set-volume");
        assertThat(plan.settled()).isEmpty();
    }

    @Test
    void commandsOfDifferentFamiliesNeverSupersedeEachOtherAndCoversIsNotAskedAcrossFamilies() {
        FakeCommandSpec strict = FakeCommandSpec.named("strict").family(TestSpecs.VOLUME)
            .covers(earlier -> {
                throw new AssertionError("covers is asked only for the same family");
            }).build();
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.group(), 1), queued(TestSpecs.plain("p"), 2)),
            queued(strict, 3));
        assertThat(names(plan)).containsExactly("group", "p", "strict");
        PlanResult.Plan reverse = plan(List.of(queued(TestSpecs.setVolume(1), 1)), queued(TestSpecs.group(), 2));
        assertThat(names(reverse)).containsExactly("set-volume", "group");
    }

    @Test
    void aCommandWithNoFamilyIsNeverSuperseded() {
        FakeCommandSpec coverAll = FakeCommandSpec.named("cover-all").family(TestSpecs.LIGHTING)
            .covers(earlier -> true).build();
        PlanResult.Plan plan = plan(List.of(queued(TestSpecs.plain("p"), 1)), queued(coverAll, 2));
        assertThat(names(plan)).containsExactly("p", "cover-all");
    }

    // Combining

    @Test
    void aMergeKeepsTheLaterIdAndClientAndTheEarlierEnqueueTime() {
        QueuedCommand first = queued(TestSpecs.volumeUp(1), 1, T0);
        QueuedCommand second = queued(TestSpecs.volumeUp(1), 2, T0.plusSeconds(4));
        PlanResult.Plan plan = plan(List.of(first), second);
        assertThat(plan.queue()).hasSize(1);
        QueuedCommand merged = plan.queue().getFirst();
        assertThat(merged.id()).isEqualTo(id(2));
        assertThat(merged.clientId()).isEqualTo("client-2");
        assertThat(merged.enqueuedAt()).isEqualTo(T0);
        assertThat(merged.resource()).isEqualTo(LOUNGE);
        assertThat(((FakeCommandSpec) merged.spec()).payload()).isEqualTo(2);
        assertThat(plan.settled()).containsExactly(new Settled(first, new Outcome.Merged(id(2))));
    }

    @Test
    void aCancelOutRecordsTwoNoopOutcomesAndNothingStaysQueued() {
        QueuedCommand first = queued(TestSpecs.toggle(), 1);
        QueuedCommand second = queued(TestSpecs.toggle(), 2);
        PlanResult.Plan plan = plan(List.of(first), second);
        assertThat(plan.queue()).isEmpty();
        assertThat(plan.settled()).containsExactly(
            new Settled(first, new Outcome.Succeeded(true, null)),
            new Settled(second, new Outcome.Succeeded(true, null)));
    }

    @Test
    void aCancelOutSkipsSupersession() {
        QueuedCommand before = queued(TestSpecs.on(), 1);
        FakeCommandSpec greedy = FakeCommandSpec.named("toggle").family(TestSpecs.LIGHTING)
            .covers(earlier -> true).combine(earlier -> Optional.of(new Combination.CancelOut())).build();
        PlanResult.Plan plan = plan(List.of(before, queued(TestSpecs.toggle(), 2)), queued(greedy, 3));
        assertThat(names(plan)).containsExactly("on");
        assertThat(plan.settled()).hasSize(2);
    }

    @Test
    void aCancelOutRemovesADependentToggleSoALaterCommandSupersedesAcrossTheGap() {
        PlanResult.Plan cancelled = plan(List.of(queued(TestSpecs.on(), 1), queued(TestSpecs.toggle(), 2)),
            queued(TestSpecs.toggle(), 3));
        assertThat(names(cancelled)).containsExactly("on");
        PlanResult.Plan later = plan(cancelled.queue(), queued(TestSpecs.off(), 4));
        assertThat(names(later)).containsExactly("off");
        assertThat(outcomesOf(later)).containsExactly(new Outcome.Superseded(id(4)));
    }

    // The bound

    private static List<QueuedCommand> plains(int count) {
        List<QueuedCommand> queue = new ArrayList<>();
        for (int i = 0; i < count; i++) {
            queue.add(queued(TestSpecs.plain("p" + i), 100 + i));
        }
        return queue;
    }

    @Test
    void sixteenQueuedCommandsAreAccepted() {
        PlanResult.Plan plan = plan(plains(15), queued(TestSpecs.plain("last"), 1));
        assertThat(plan.queue()).hasSize(16);
    }

    @Test
    void theSeventeenthIsFull() {
        assertThat(QueuePlanner.plan(plains(16), queued(TestSpecs.plain("last"), 1)))
            .isEqualTo(new PlanResult.Full());
    }

    @Test
    void aMergeIntoAFullQueueIsAccepted() {
        List<QueuedCommand> queue = plains(15);
        queue.add(queued(TestSpecs.volumeUp(1), 50));
        PlanResult.Plan plan = plan(queue, queued(TestSpecs.volumeUp(1), 51));
        assertThat(plan.queue()).hasSize(16);
        assertThat(plan.queue().getLast().id()).isEqualTo(id(51));
    }

    @Test
    void aSupersedingCommandIsAcceptedInAFullQueue() {
        List<QueuedCommand> queue = plains(15);
        queue.add(queued(TestSpecs.on(), 50));
        PlanResult.Plan plan = plan(queue, queued(TestSpecs.off(), 51));
        assertThat(plan.queue()).hasSize(16);
        assertThat(outcomesOf(plan)).containsExactly(new Outcome.Superseded(id(51)));
    }

    @Test
    void aCancelOutIsAcceptedInAFullQueue() {
        List<QueuedCommand> queue = plains(15);
        queue.add(queued(TestSpecs.toggle(), 50));
        PlanResult.Plan plan = plan(queue, queued(TestSpecs.toggle(), 51));
        assertThat(plan.queue()).hasSize(15);
    }
}
