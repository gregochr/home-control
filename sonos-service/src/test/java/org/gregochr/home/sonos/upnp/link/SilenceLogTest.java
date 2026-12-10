package org.gregochr.home.sonos.upnp.link;

import static org.assertj.core.api.Assertions.assertThat;

import org.gregochr.home.sonos.device.EventService;
import org.gregochr.home.sonos.testing.FakeIds;
import org.gregochr.home.sonos.testing.LogCapture;
import org.junit.jupiter.api.Test;

class SilenceLogTest {

    private static final LinkKey ONE = new LinkKey(FakeIds.player(1), EventService.AV_TRANSPORT);
    private static final LinkKey TWO = new LinkKey(FakeIds.player(1), EventService.RENDERING_CONTROL);

    private final SilenceLog log = new SilenceLog();

    @Test
    void aKeyIsRefusedOnceUntilItIsGrantedOrForgotten() {
        assertThat(log.refuse(ONE)).isTrue();
        assertThat(log.refuse(ONE)).isFalse();
        assertThat(log.refuse(TWO)).isTrue();
        assertThat(log.grant(ONE)).isTrue();
        assertThat(log.grant(ONE)).isFalse();
        log.forget(TWO);
        assertThat(log.grant(TWO)).isFalse();
        assertThat(log.refuse(ONE)).as("a new episode").isTrue();
    }

    @Test
    void clearingForgetsEveryKey() {
        log.refuse(ONE);
        log.refuse(TWO);
        log.clear();
        assertThat(log.grant(ONE)).isFalse();
        assertThat(log.grant(TWO)).isFalse();
    }

    @Test
    void anEpisodeIsEndedOnceHoweverManyPathsEndIt() {
        try (LogCapture capture = new LogCapture()) {
            log.unheard(ONE).run();
            Runnable first = log.ended(ONE);
            Runnable second = log.ended(ONE);
            first.run();
            second.run();
            log.ended(TWO).run();
            assertThat(capture.messages()).filteredOn(message -> message.startsWith("A subscription is no longer"))
                .hasSize(1);
        }
    }

    @Test
    void aRefusalOpensAnEpisodeTooAndDroppingOrClosingEndsItWithNoLine() {
        try (LogCapture capture = new LogCapture()) {
            log.refuse(ONE);
            log.refuse(TWO);
            log.forget(ONE);
            log.clear();
            log.ended(ONE).run();
            log.ended(TWO).run();
            assertThat(capture.messages()).isEmpty();
            log.refuse(ONE);
            log.ended(ONE).run();
            assertThat(capture.messages()).hasSize(1);
        }
    }

    @Test
    void aRepeatedRefusalAfterTheSilenceEndedOpensNoNewEpisode() {
        try (LogCapture capture = new LogCapture()) {
            assertThat(log.refuse(ONE)).isTrue();
            log.ended(ONE).run();
            assertThat(capture.messages()).hasSize(1);
            assertThat(log.refuse(ONE)).as("still refused: not a new WARN").isFalse();
            log.ended(ONE).run();
            assertThat(capture.messages()).as("no INFO for an episode that was never warned").hasSize(1);
        }
    }
}
