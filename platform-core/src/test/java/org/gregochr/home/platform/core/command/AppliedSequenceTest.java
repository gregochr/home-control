package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatIllegalArgumentException;
import static org.assertj.core.api.Assertions.assertThatIllegalStateException;
import static org.assertj.core.api.Assertions.assertThatNullPointerException;

import org.gregochr.home.platform.core.ResourceId;
import org.junit.jupiter.api.Test;

/**
 * The applied ledger by sequence, which a ramp uses to record a member's write under the member's own base (STEP-9
 * 2.4): a write recorded at a sequence is found "newer" only by a caller whose own sequence is lower.
 */
class AppliedSequenceTest {

    private static final CommandFamily LIGHTING = CommandFamily.of(TestSpecs.LIGHTING);

    private final QueueHarness h = new QueueHarness("lounge", "kitchen");
    private final ResourceId lounge = QueueHarness.room("lounge");
    private final ResourceId kitchen = QueueHarness.room("kitchen");
    private final CommandLedger ledger = h.queues.ledger();

    @Test
    void aWriteRecordedBySequenceIsNewerOnlyThanLowerSequences() {
        ledger.recordApplied(lounge, LIGHTING, 7L);

        assertThat(ledger.newerApplied(lounge, LIGHTING, 6L)).isTrue();
        assertThat(ledger.newerApplied(lounge, LIGHTING, 7L)).as("a write is not newer than its own sequence")
            .isFalse();
        assertThat(ledger.newerApplied(lounge, LIGHTING, 8L)).isFalse();
    }

    @Test
    void anOlderSequenceNeverLowersWhatWasRecorded() {
        ledger.recordApplied(lounge, LIGHTING, 9L);
        ledger.recordApplied(lounge, LIGHTING, 3L);

        assertThat(ledger.newerApplied(lounge, LIGHTING, 8L)).isTrue();
    }

    @Test
    void theRecordIsKeptPerResourceAndFamily() {
        ledger.recordApplied(lounge, LIGHTING, 7L);

        assertThat(ledger.newerApplied(kitchen, LIGHTING, 1L)).isFalse();
        assertThat(ledger.newerApplied(lounge, CommandFamily.of(TestSpecs.GROUPING), 1L)).isFalse();
    }

    @Test
    void aSequenceRecordIsWhatTheResourceHasAppliedToo() {
        ledger.recordApplied(lounge, LIGHTING, 12L);

        assertThat(ledger.appliedSequence(lounge)).isEqualTo(12L);
        assertThat(ledger.appliedSequence(kitchen)).isZero();
    }

    @Test
    void validatesItsParts() {
        ResourceId nowhere = QueueHarness.room("nowhere");

        assertThatIllegalArgumentException().isThrownBy(() -> ledger.recordApplied(nowhere, LIGHTING, 1L))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.newerApplied(nowhere, LIGHTING, 1L))
            .withMessageContaining("hue:rooms/nowhere");
        assertThatNullPointerException().isThrownBy(() -> ledger.recordApplied(lounge, null, 1L))
            .withMessage("family");
        assertThatNullPointerException().isThrownBy(() -> ledger.newerApplied(lounge, null, 1L))
            .withMessage("family");
    }

    @Test
    void aLedgerMadeWithoutQueuesRefusesBoth() {
        CommandLedger none = CommandLedger.unavailable();

        assertThatIllegalStateException().isThrownBy(() -> none.recordApplied(lounge, LIGHTING, 1L));
        assertThatIllegalStateException().isThrownBy(() -> none.newerApplied(lounge, LIGHTING, 1L));
        assertThatIllegalStateException().isThrownBy(() -> none.reads(lounge));
        assertThatIllegalStateException().isThrownBy(() -> none.sequenceOf(new CommandId(java.util.UUID.randomUUID())));
    }

    @Test
    void theReadsOfAResourceAnswerWhatTheLedgerDoesWithoutLookingTheQueueUpAgain() {
        ResourceReads reads = ledger.reads(lounge);
        ledger.recordApplied(lounge, LIGHTING, 7L);

        assertThat(reads.newerApplied(LIGHTING, 6L)).as("a write recorded after the reads were found is seen").isTrue();
        assertThat(reads.newerApplied(LIGHTING, 7L)).isFalse();
        assertThat(reads.newerApplied(CommandFamily.of(TestSpecs.GROUPING), 1L)).isFalse();
        assertThat(ledger.reads(kitchen).newerApplied(LIGHTING, 1L)).as("another resource's").isFalse();
        assertThat(reads.ramp()).isEqualTo(ledger.ramp(lounge)).isEmpty();
    }

    @Test
    void theReadsValidateTheirParts() {
        ResourceReads reads = ledger.reads(lounge);

        assertThatNullPointerException().isThrownBy(() -> reads.newerApplied(null, 1L)).withMessage("family");
        assertThatIllegalArgumentException().isThrownBy(() -> ledger.reads(QueueHarness.room("nowhere")))
            .withMessageContaining("hue:rooms/nowhere");
    }

    @Test
    void aCommandsSequenceIsFoundOnlyWhileTheQueuesKnowTheCommand() {
        CommandId known = h.enqueue("lounge", TestSpecs.on());

        assertThat(ledger.sequenceOf(known)).isPresent();
        assertThat(ledger.sequenceOf(new CommandId(java.util.UUID.randomUUID()))).isEmpty();
        assertThatNullPointerException().isThrownBy(() -> ledger.sequenceOf(null)).withMessage("command");
    }
}
