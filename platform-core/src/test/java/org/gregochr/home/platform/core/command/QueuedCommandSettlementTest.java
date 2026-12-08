package org.gregochr.home.platform.core.command;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;

import org.gregochr.home.platform.core.testing.FakeCommandSpec;
import org.junit.jupiter.api.Test;

/** The once-only settlement marker of a command: shared by its copies, claimed once, and not part of equality. */
class QueuedCommandSettlementTest {

    private final QueuedCommand command = new QueuedCommand(FakeCommandSpec.named("on").build(),
        new CommandId(new UUID(0, 1)), QueueHarness.room("lounge"), Instant.EPOCH, "client", 1L, 5L);

    @Test
    void onlyTheFirstClaimWins() {
        assertThat(command.settlement().claim()).isTrue();
        assertThat(command.settlement().claim()).isFalse();
    }

    @Test
    void anAcceptedCopySharesTheMarkerSoItIsClaimedOnceForBoth() {
        QueuedCommand accepted = command.accepted(7L, 9L);

        assertThat(accepted.settlement()).isSameAs(command.settlement());
        assertThat(accepted.settlement().claim()).isTrue();
        assertThat(command.settlement().claim()).isFalse();
    }

    @Test
    void theMarkerTakesNoPartInEquality() {
        QueuedCommand sameCommandWithAnotherMarker = new QueuedCommand(command.spec(), command.id(),
            command.resource(), command.enqueuedAt(), command.clientId(), command.sequence(), command.enqueuedTick());

        assertThat(sameCommandWithAnotherMarker.settlement()).isNotSameAs(command.settlement());
        assertThat(sameCommandWithAnotherMarker).isEqualTo(command).hasSameHashCodeAs(command);
        assertThat(command.settlement()).isNotEqualTo("not a marker");
    }
}
