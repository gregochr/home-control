package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.ArrayList;
import java.util.List;

import org.gregochr.home.platform.core.testing.ManualClock;
import org.gregochr.home.sonos.device.CallResult;
import org.gregochr.home.sonos.device.PlayerId;
import org.gregochr.home.sonos.device.Reason;
import org.gregochr.home.sonos.device.Step;
import org.gregochr.home.sonos.testing.FakeIds;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

/** A player's status says nothing until a contact has succeeded or failed. */
class PlayerContactTest {

    private static final PlayerId ONE = FakeIds.player(1);

    private final ManualClock clock = new ManualClock();
    private final List<PlayerId> changes = new ArrayList<>();
    private final PlayerHealth health = new PlayerHealth(changes::add, clock.ticker());

    @BeforeEach
    void track() {
        health.track(ONE);
    }

    private boolean contacted() {
        return health.status(ONE).contacted();
    }

    @Test
    void anAnswerIsAContact() {
        health.record(ONE, health.mark(ONE), new CallResult.Ok<>("x"));

        assertThat(contacted()).isTrue();
    }

    @Test
    void anAnswerThatSaysNothingIsAContactAndIsTold() {
        health.answered(ONE, health.mark(ONE));

        assertThat(contacted()).isTrue();
        assertThat(changes).containsExactly(ONE);
    }

    @Test
    void aRefusedConnectionIsAContactThatFailedAndIsToldThoughThePlayerWasOfflineAlready() {
        health.record(ONE, health.mark(ONE), new CallResult.Unreachable<String>(Reason.CONNECT_REFUSED, Step.PLAY));

        assertThat(contacted()).isTrue();
        assertThat(changes).containsExactly(ONE);
    }

    @Test
    void aForbiddenAnswerIsAContact() {
        health.apiDisabled(ONE, health.mark(ONE));

        assertThat(contacted()).isTrue();
    }

    @Test
    void aTimeoutAloneIsNot() {
        health.record(ONE, health.mark(ONE), new CallResult.TimedOut<String>(Step.PLAY));

        assertThat(contacted()).isFalse();
    }
}
